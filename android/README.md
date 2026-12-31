# android/ — 새 Android 앱

2026-12-21 스택 전환(ADR [0031](../docs/adr/0031-native-apps-with-per-platform-logic.md))으로 빈 프로젝트에서 새로 쓰는 Android 앱이다. 계획은 [native-migration-plan](../docs/native-migration-plan.md) 2절, 모듈 경계는 ADR [0034](../docs/adr/0034-android-app-modules.md), 울림 정책은 ADR [0016](../docs/adr/0016-android-ringing-policy.md).
옛 앱(`androidApp`, 0.2.x)과 `shared/*`는 동결이고 이 빌드는 그것들에 의존하지 않는다(의존할 길도 없다: 루트 빌드와 따로 도는 독립 Gradle 빌드).

지금 단계: **R2**(로그인 없이 쓰는 로컬 알람, 아래 절). 1부(편집·저장·예약), 2부 1단계(예약 한도), 2단계 앞부분(울림 FGS·울림 화면·스누즈·해제·제한 알림·fail-open)까지 했다.
2단계 뒷부분(2-2b)은 셋으로 나눈다: 복구 수신기와 주기 대사(2-2b-1, 했음, ADR [0040](../docs/adr/0040-android-recovery.md)), Direct Boot 사본(2-2b-2, 했음, ADR [0041](../docs/adr/0041-android-direct-boot-copy.md)), 권한 안내(2-2b-3, 울림 준비 화면: 정확 권한·백그라운드 제한·알림·전체 화면 알림).
R0은 빈 앱, 모듈 뼈대, Hilt, Navigation Compose, 생성된 문구·토큰, CI 잡. R1은 `:core:logic` 알람 로직과 `shared/fixtures` 러너.
**R3**(계정·동기화, ADR [0043](../docs/adr/0043-android-account-sign-in.md))는 R3-1 인증·기기 등록(했음, 아래 「계정」) → R3-2 동기화 읽기(1단계 계정 원장·읽기·ACK 했음, ADR [0044](../docs/adr/0044-android-account-sync-read.md), 아래 「계정 동기화」. 2단계 계정 알람을 알람 코어에: 1부 진행 중, ADR [0045](../docs/adr/0045-android-account-alarms-in-the-alarm-core.md), 아래 「계정 알람과 알람 코어」) → R3-3 실시간 → R3-4 쓰기·outbox → R3-5 기기 목록·철회 → 실기기 B. 그룹은 R4.

## 명령

저장소 최상위에서(이 폴더의 wrapper를 쓴다. 루트 `./gradlew`는 루트 빌드의 Gradle이라 AGP 9.5를 못 돌린다):

```sh
android/gradlew -p android test assembleDebug     # CI android-next 잡과 같은 명령(Firebase 없음)
android/gradlew -p android :core:logic:test       # fixture 러너만(실패하면 `스위트/케이스: 무엇 기대 <x> 실제 <y>` 목록)
node ui-contract/scripts/android-res.mjs --write  # ui-contract를 고친 뒤 생성물 다시 쓰기
node ui-contract/scripts/android-res.mjs --check  # 생성물이 원본과 같은지(CI web and contract checks 잡)
.github/ci/android-contract.sh                    # 계정 계약 시험(CI android contract (go) 잡): 배포 compose의 Go 서버에 앱의 클라이언트로
```

빌드 속성(계정, ADR 0043): `-PlarmuApiBaseUrl=<…/api/v1>`(debug 기본 `http://10.0.2.2:8080/api/v1`, release는 주지 않으면 로그인 없음), `-PlarmuDevAuth=true`(debug만, `dev:<subject>` 토큰, dev-insecure 서버), `-PlarmuFirebase=true`(Google 로그인, `android/app/src/<buildType>/google-services.json`, gitignore·출력 금지), `-PlarmuContractBaseUrl=<…/api/v1>`(`:core:data` 계약 시험, 없으면 건너뜀).

Android SDK 위치는 `android/local.properties`의 `sdk.dir`(gitignore의 비밀 구역) 또는 환경 변수 `ANDROID_HOME`으로 준다(CI는 `ANDROID_HOME`). 컴파일에 SDK 플랫폼 `android-37.2`가 필요하다(`sdkmanager 'platforms;android-37.2'`).

## 모듈

| 모듈 | 종류 | 내용 | 의존 |
|---|---|---|---|
| `:app` | Android 앱 | `Application`(Hilt 루트), `MainActivity`, 내비게이션 그래프, 매니페스트, 서명 | 전부 |
| `:core:logic` | **순수 Kotlin/JVM** | 알람 로직과 `shared/fixtures` 러너(R1). Android SDK 없음 | kotlinx-serialization-json만(시간은 JDK `java.time`) |
| `:core:data` | Android 라이브러리 | Room 원장(R2), 계정(R3-1: 세션 저장소, Retrofit·OkHttp API, ID 토큰, 로그인·갱신, 계약 시험), 계정 원장과 동기화(R3-2), 리포지토리, 옛 앱 데이터 가져오기(R5) | `:core:logic` |
| `:core:alarm` | Android 라이브러리 | 대사·예약(R2 1부, 예산 2부 1단계), 수신기, 울림 FGS·알림·소리(2부 2단계), 복구 수신기·WorkManager 주기 대사(2-2b-1), DE 사본(2-2b-2), 울림 준비 읽기(`ready/`, 2-2b-3) | `:core:logic`, `:core:data` |
| `:core:designsystem` | Android 라이브러리 | 테마, 토큰, 공용 컴포넌트, 모든 계약 문구(`R.string.*`) | — |
| `:feature:today` | Android 라이브러리 | 오늘 화면: 로컬 알람 목록, 남은 시간, 켜기·끄기, 울림 준비 띠와 머리의 진입점 | `:core:designsystem`, `:core:alarm` |
| `:feature:edit` | Android 라이브러리 | 알람 편집: 시각, 반복, 이름, 스누즈 간격, 울림 방식, 알람음, 삭제 | `:core:designsystem`, `:core:alarm` |
| `:feature:ringing` | Android 라이브러리 | 울림 화면 `app.larmu.engine.AlarmActivity`(잠금 화면 위, 따로 된 태스크, 내비게이션 그래프 밖), 울림 알림 문구(`RingingTexts`)와 채널 이름(ADR [0038](../docs/adr/0038-android-ringing.md)) | `:core:designsystem`, `:core:alarm` |
| `:feature:readiness` | Android 라이브러리 | 울림 준비 화면: 검사마다 상태, 이유, 설정 열기(시스템 화면), 알림 권한 묻기 | `:core:designsystem`, `:core:alarm` |
| `:feature:account` | Android 라이브러리 | 계정 화면(R3-1): Google 로그인(없으면 이유), 약관, debug의 dev 로그인, 로그인한 계정과 알람 받기 여부, 세션이 끝난 이유 | `:core:designsystem`, `:core:data` |

다른 `:feature:*`(함께, 기록, 설정, 시작·로그인, QR 승인)는 그 단계에서 더한다. 기능 모듈이 늘어 같은 `android {}` 설정이 반복되면 그때 `build-logic` 컨벤션 플러그인으로 묶는다.

## 알람 로직과 fixture 러너 (R1, native-migration-plan 3.3·3.4)

`:core:logic`(`app.larmu.core.logic`)은 옛 `shared/domain`을 옮기지 않고 `shared/fixtures/SPEC.md`와 fixture만 보고 새로 썼다. 패키지:
`time`(instant 표기, 벽시계 → instant), `plan`(회차 계획, UUIDv5 회차 ID), `ring`(지연 복구, 멤버 reducer, 대사), `sync`(revision·epoch, 기기 사본, 편집 CAS),
`consent`(행동별 동의, 임시 동의, 오프라인 재동의), `draft`(대기 초안, 3-way 병합), `protocol`(wire 코덱, FCM data, 수신 검사), `sound`(알람음 id), `sun`(일출·일몰, 시간대 대표 장소).

- 시간은 `kotlinx-datetime` 대신 JDK `java.time`을 쓴다. ADR 0034가 허용한 두 라이브러리 중 하나를 쓰지 않은 것이다. JVM에서는 kotlinx-datetime도 `java.time`에 맡기므로 결과(DST 공백·중복 처리 SPEC 2.4, tzdb)가 같고, Android(minSdk 29)에는 `java.time`이 기본으로 있어 예약·Room과 변환이 없다.
- 러너: `src/test/.../conformance/FixtureConformanceTest.kt`. Gradle이 저장소의 `shared/fixtures`와 매니페스트를 시스템 속성으로 넘기고 테스트 입력으로 선언한다(fixture를 고치면 다시 돈다).
  매니페스트 [`core/logic/fixture-manifest.json`](core/logic/fixture-manifest.json)이 스위트·섹션별 적용과 제외 이유를 적는다(SPEC 7.4의 단말 열, `sunTimes`·`sha1`·`stringEscaping`도 적용, `sound` `resourcePath`는 데스크톱 경로라 제외).
- 러너는 SPEC 7.1대로 fixture 목록과 매니페스트가 다르거나, 적용 섹션의 판정 수가 원소 수와 다르거나, 모르는 섹션·`event`·`op`·`kind`나 `check`·`expected`의 모르는 키가 있으면 실패한다(동결된 `shared/conformance`와 달리 모르는 키도 실패).
- 시간대 대표 장소 표(`sun`)는 빌드 때 `shared/fixtures/data/zone-coordinates.json`을 바이트 그대로 자원으로 복사한다(`zoneTable` 태스크).
- `protocol` 본문 DTO는 메시지 11종 모두다(R3-2). fixture가 판정하는 셋(ALARM_UPSERT, STOP_OCCURRENCE, SYNC_FETCH_HINT)은 fixture대로, 나머지 형식과 서버 계약의 나머지 필드는 server-go `domain.EncodeBody`의 순서·이름대로다. `Wire.decodeBody(strict = true)`는 모르는 멤버를 거부한다(계약 시험용, 기기는 무시하며 읽음).
- 단말 tzdb 판정(계획 3.4-5, 실기기 4대)은 R1 범위 밖이다(계획 3.3 "새 Android(단말)" 행).

## 로컬 알람 (R2, native-migration-plan 2.4 R2, PRD 6.3, ADR 0016·0035·0037·0038)

판정은 모두 `:core:logic`이 한다(회차 계획 `AlarmPlan`, 편집 CAS `AlarmEdits`, 대사 `Reconciler`, 지연 복구, 멤버 reducer). Android 쪽은 저장과 OS 호출만 한다.

- 저장(`:core:data`, Room `larmu.db`, 자격 증명 암호화 저장소): `alarm`(제목·revision·삭제 표시·스누즈 간격·알람음·울림 방식), `schedule_version`(규칙 버전, 바뀌지 않음),
  `occurrence`(이 기기가 다룬 회차: 취소 표시·종료), `occurrence_event`(reducer가 받아들인 사건만, 순서대로 다시 돌리면 같은 상태), `os_reservation`(AlarmManager에 요청한 것: 종류·시각·서 있는 알람(알람 시계/부정확/둘 다/없음)·부팅 번호·전달 시각).
  스키마는 `core/data/schemas/`로 내보낸다. 첫 출시(R6) 전까지는 버전 1을 그대로 고치고, 그 뒤로는 마이그레이션과 시험을 붙인다. 데이터베이스는 `dagger.Lazy`로만 닿는다(ADR 0034).
- 편집(FR-001): 규칙이 바뀌면 저장한 순간부터 유효한 새 버전(`AlarmEdits`, 밀리초로 저장), 설정·제목만 바꾸면 버전은 그대로. 시간대는 만든 때 기기의 IANA 이름으로 고정(PRD 6.3.8).
  일회성은 그 시각의 다음 날짜(오늘 지나면 내일). 울린 뒤의 일회성은 꺼진 것으로 보이고(옛 앱의 spent), 켜면 다음 날짜로 옮긴다. 편집은 꺼진 알람을 켜지 않는다. 빈 이름은 저장할 때 `alarm.default`(그때 언어)로 넣는다(옛 앱과 같음). 새 알람은 기기 현재 시각(분 단위)에서 시작한다(2026-12-02 사용자 결정, 그대로 저장하면 내일 그 시각).
- 대사(`AlarmEngine`, 직렬): 알람마다 `Reconciler` 결정을 적용한다. REGISTER(다음 2회차)·스누즈·지연·재개는 원장에 회차를 먼저 쓰고 예약, CANCEL은 OS 취소 뒤 영구 취소 표시, 놓침은 사건 기록과 종료, 만료는 종료,
  어떤 결정도 원하지 않는 예약은 취소한다. AlarmManager에는 무엇을 갖고 있는지 물을 수 없고, 다시 물으면 기존 예약을 바꾼다(새 트리거는 적어도 5초 뒤, 전달 중인 것은 두 번 온다).
  회차 하나의 OS 알람은 둘까지다: 알람 시계와 부정확 알람이고 PendingIntent는 따로다(PRD 6.3.3, ADR 0035). 원장 예약 기록(`os_reservation`)은 그 가운데 서 있는 것을 말한다(`ALARM_CLOCK`·`INEXACT`·`BOTH`, 하나도 없으면 `FAILED`).
  이 부팅(`Settings.Global.BOOT_COUNT`)에 지금 계획과 같은 트리거로 요청해 아직 전달되지 않은 기록이면 알람마다 따로 판단한다(PRD 6.3.10 재실행 복구). 서 있는 알람은 다시 묻지도 취소하지도 않고, 사라진 알람만 다시 묻는다. 강제종료의 증거는 시각을 기억해 두는 것이 아니어서 시계를 뒤로 돌려도 가려지지 않는다. "이미 왔다"는 적어 둔 시각으로 보므로 되돌린 시계에서는 늦게 안다(ADR 0038 "받아들인 것"):
  - 알람 시계(정확 권한이 있을 때): 기록에 있으면 사라졌다는 증거가 있을 때만 다시 묻고, 그때는 트리거 직전에도 묻는다(바꿀 것이 없다). 증거는 셋이다.
    - PendingIntent가 없다(`FLAG_NO_CREATE`, Android 15+ 강제종료는 PendingIntent도 취소한다). 있다고 알람이 있는 것은 아니다(시스템은 잡고 있는 것이 없어진 PendingIntent를 얼마 뒤에야 거둔다).
    - 아직 오지 않았고(다음 알람 시계를 읽은 때보다 5초 넘게 남음) 다음 알람 시계(`getNextAlarmClock`, 모든 앱)가 없거나 그보다 늦다. AlarmManager는 가진 알람 시계 중 가장 이른 것을 보여 주므로, 우리 것이 있으면 그것이나 더 이른 것이 보인다. 부정확 알람은 여기 보이지 않는다.
    - 이미 왔다(`TRIGGER_CAME`, ADR 0038 결정 9·10). 알람 시계는 제 시각에, 그보다 가깝게 요청했으면 AlarmManager가 요청을 받은 5초 뒤에 오고(`FUTURITY`), AlarmManager는 그때 알람을 놓는다.
      우리는 받은 때를 모르므로 요청 호출이 `SET`으로 돌아온 직후의 시각(`registeredAt`, 받은 때 이후)을 적고, 가장 늦은 때 `firesBy` = max(트리거, `registeredAt` + 5초)를 쓴다.
      `firesBy`에서 `SLACK`(5초)이 더 지났는데 트리거 기록이 없고 PendingIntent가 남아 있으면, 그 트리거를 받은 프로세스가 기록 전에 끝난 것이다(롤백). 그래서 1분 안이어도 서 있지 않은 것으로 본다. 그 전에는 두고, 판정이 바뀌는 때 다시 본다(재확인, 아래 `Reconciles`).
      울림 창 끝이 가까우면 그렇게 기다리지 않는다(기다림의 끝 `lastWait`, ADR 0038 결정 10). 늦은 울림·재개의 기다림은 그 울림의 끝 − `RECHECK_LAG`(5초) − 10초를 넘지 않는다(`firesBy`보다 앞서지는 않음). 그 뒤의 대사는 `firesBy`가 지난 알람 시계를 왔다고 보고 그 자리에서 다시 묻는다. AlarmManager가 아직 들고 있던 것이어도 몇 초 밀릴 뿐 창 안에 온다.
      예외는 이 프로세스에 같은 시각의 트리거가 계속 오는 경우다. AlarmManager는 한 시각의 알람을 한꺼번에 넘기고 프로세스는 하나씩 받으므로, 그 시각의 나머지는 오는 중이다(`momentsHere`, 같은 시각 100개 묶음).
      그 시각의 트리거가 마지막으로 오거나 처리된 뒤 `SLACK`까지만(울림 창 끝이 가까우면 `lastWait`까지만) 그렇게 본다. 앞 프로세스가 받다가 끝난 하나는 새 프로세스에 오지 않는다. 아직 오는 트리거를 다시 물어도 그 트리거는 그대로 와서 울리고, 새 알람만 남는다.
    기록에 없는 알람 시계(권한이 없는 동안 기록에서 뺀 것, 거절된 것)도 다시 묻되, 트리거 앞뒤 1분 안이면 위 증거가 있을 때만 묻는다. 살아서 곧 올 수 있다.
  - 부정확 알람: 알람 시계가 서지 못한 회차(권한 없음, 거절)와 쌍을 두는 회차(아래)에 필요하다. 기록에 있으면 PendingIntent가 있는 동안 서 있는 것으로 본다. 늦은 울림·재개의 것은 창이 없으므로 `firesBy` + 1분이 지나면(울림 창 끝이 가까우면 `lastWait`이 지나면) 사라진 것으로 본다(ADR 0038 결정 10). 필요한데 서 있지 않으면 묻는다. 더하는 것은 교체가 아니라서 트리거 직전에도 한다.
  회차를 계획대로 새로 묻는 경우는 넷이다(아래). 새 트리거로 알람이 하나라도 서면 서지 못한 쪽의 옛 알람은 취소한다(아무도 기다리지 않는 시각에 온다).
  다만 새로 물은 알람 시계가 거절되고 부정확 알람만 섰는데, 옛 알람 시계가 같은 트리거의 것이거나 올 때 아직 울릴 늦은 울림·재개의 것이면 남긴다. AlarmManager는 거절할 때 아무것도 지우지 않으니 그 알람은 그대로 온다(ADR 0038 결정 10, 기록에는 없음).
  하나도 서지 못하면(한도) 아무것도 취소하지 않는다. AlarmManager는 옛 알람을 지우기 전에 거절하므로, 갖고 있던 알람이 제 트리거(종류·시각)를 실은 채 그대로 있다.
  이 부팅에 요청해 아직 전달되지 않은 기록도 그대로 두고, 아직 서 있을 수 있는 알람만 말하게 한다(위 판단 그대로. 이미 온 알람 시계와 강제종료 뒤의 알람은 서 있지 않은 것으로 본다. 하나도 없으면 `FAILED`). 대사마다 다시 묻는다.
  - 이 부팅의 기록이 없거나, 그 트리거가 전달됐고 계획이 더 뒤 시각을 원한다. 다른 부팅에 요청한 예약은 남아 있지 않으니 곧 울릴 것까지 다시 묻는다.
  - 이 부팅에 건 감시 작업이 없다(모든 회차). 모두 요청한 대사 뒤에 JobScheduler 작업 하나(`AlarmSentinelService`, 영속 아님, 10년 뒤라 실행되지 않음)를 걸고 건 부팅 번호를 원장(`engine_state`)에 적는다. 강제종료는 알람과 함께 이것을 지우고(Android 14 이하에서 PendingIntent가 남아도), 재부팅·앱 비활성화·삭제도 지운다. 최근 앱 화면에서 밀어 닫기·작업 관리자 중지·메모리 회수·충돌·업데이트는 남긴다.
    프로세스 첫 대사에서 읽는다(강제종료는 프로세스를 끝낸다). 없으면 곧 울릴 것까지 모두 다시 묻고, 그 대사가 끝까지 간 뒤에만 다시 건다. 등록이 거부되면 기록을 지운다. 이 부팅에 선 적이 없는 감시 작업이 없는 것과 JobScheduler가 답하지 않는 것은 증거가 아니다(아래 직접 증거만 쓴다).
    앱 비활성화는 감시 작업만 지우고 알람은 남길 수 있다(redroid Android 15에서 확인). 다시 켠 뒤 첫 대사가 모두 다시 물어, 그때 5초 안 트리거는 늦어지고 전달 중인 것은 두 번 올 수 있다.
  - 정확 권한이 있고 기록의 알람 시계가 왔는데(`firesBy` + `SLACK`이 지났고, 1분 넘게 지났거나 위 `TRIGGER_CAME`) 전달 기록이 없다(알람 시계는 제때 온다). 부정확 알람은 늦게 올 수 있어 지났다는 것만으로는 묻지 않는다(늦은 울림·재개의 것은 위).
  - 기록이 계획과 다른 트리거다(종류·시각). 옛 트리거가 1분 창([트리거 − 1분, `firesBy` + 1분]) 안이면 곧 오거나 전달 중이니, 두 알람이 모두 사라졌다는 증거가 있을 때만 한다(같은 시각의 두 알람도 서로를 다시 묻지 않는다). 지연·재개는 물은 때부터 유효해 시각을 비교하지 않는다(다시 물으면 뒤로 밀린다).
  - 늦은 울림·재개는 지금 물으면 `FUTURITY` + `SLACK` 뒤에야 올 수 있다. 그때 이미 울릴 수 없으면 PendingIntent가 있는 알람 위에 묻지 않는다(`TOO_LATE`, 그 알람이 제때 올 수 있는 유일한 것이다). 어떤 기다림도 이 구역에 들지 않는다(위 `lastWait`).
    이것은 그 회차를 판정할 때 보고, 원장에 회차를 쓴 뒤 AlarmManager에 묻기 직전에 그때 시계로 다시 본다(ADR 0038 결정 10, 5차 리뷰). 쓰기가 몇 초 걸려 그 사이 닫혔으면 묻지 않고 있는 것을 그대로 둔다.
  정확 권한이 지금 없다는 것은 증거가 아니다(ADR 0035). API 31·32에서 `canScheduleExactAlarms()`는 권한을 회수해도(OS가 앱의 정확 알람을 모두 취소하고 프로세스를 끝낸다), 권한 대신 쓰이던 배터리 최적화 예외만 해제해도(아무것도 취소하지 않는다) false가 되고, 둘을 가를 방법이 없다. 그래서 이 이유로는 아무것도 바꾸거나 취소하지 않는다:
  - 권한이 없으면 기록은 부정확 알람만 말한다(`INEXACT`, 제한 표시). 부정확 알람이 없으면 곁에 더하고 알람 시계는 그대로 둔다. 살아 있는 알람 시계는 제때 울리고, 사라졌으면 부정확 알람이 온다.
  - 권한이 돌아오면 그 알람 시계는 기록에 없는 것이라 위 규칙대로 다시 묻는다. 회수 뒤 대사 없이 곧바로 다시 허용한 경우는 기록이 그대로라 위 증거로만 안다: 사라진 알람 시계의 PendingIntent는 잡고 있는 것이 없어 곧 거둬지고(redroid Android 15에서 6초 뒤), 그 뒤의 대사가 다시 묻는다.
    아직 거둬지지 않았고 다음 알람 시계도 다른 앱에 가려져 있으면 알 수 없다. 그동안 쌍이 있는 회차는 부정확 알람이 대신 오고, 먼 회차는 늦어도 가장 이른 회차가 될 때 부정확 알람이 곁에 생긴다(2부: 권한 허용 방송에서 알람 시계를 다시 묻는다).
  - 쌍: 권한을 회수할 수 있는 API 31·32에서는 1분 넘게 남은 회차 가운데 가장 이른 것과 그 뒤 2시간까지의 회차에 부정확 알람을 알람 시계 곁에 둔다(`BOTH`). 더 먼 회차는 알람 시계 하나다.
    회수는 정확 알람만 지우므로, 그 뒤 대사가 한 번도 돌지 않아도 가장 이른 회차의 부정확 알람이 오고 그 트리거의 대사가 나머지 회차에 부정확 알람을 건다. 부정확 알람은 1시간까지 늦을 수 있어 그사이에 시각이 되는 회차에도 쌍을 둔다(창 1시간 + 여유 1시간).
    1시간은 AlarmManager의 창이다. 배터리 사용이 "제한됨"인 앱의 부정확 알람은 앱을 열 때까지 보류되고, 앱 대기 버킷의 할당량(한 시간에 Rare 1, Frequent 2)을 다 쓴 뒤의 부정확 알람은 그만큼 뒤로 밀린다. 그때는 이 대사가 먼 회차의 시각 뒤에 돌 수 있다(ADR 0035 "받아들인 것").
    10초 안쪽으로 요청한 부정확 알람은 창이 없어 회수 때 함께 지워지므로 곧 올 회차는 기준으로 삼지 않는다.
  한도: AlarmManager는 앱 하나의 알람을 500개까지만 받고 그 뒤 요청은 교체까지 거절한다(`IllegalStateException`). 그래서 대사는 예산 안에서만 묻는다(`ReservationBudget`, ADR 0037): 전체 480, 그 가운데 계획된 회차 400.
  먼저 트리거가 온 회차와, 1분 창(트리거 − 1분부터 `firesBy` + 1분까지) 안의 서 있는 예약 가운데 사라졌다는 증거(감시 작업, PendingIntent, 다음 알람 시계, 이미 왔음)가 없는 알람을 예산과 상관없이 넣고 그만큼 뺀다(취소하면 전달 중인 것을 잃을 수 있다). 그 회차가 옆에 다시 요청할 알람은 남은 전체 안에서만 묻고, 알람이 모두 사라진 회차는 다른 회차처럼 고른다. 그다음 진행 중인 울림(스누즈, 늦은 울림, 이어 울림)이 남은 전체에서 자리를 받고, 계획된 회차는 같은 시각끼리 묶어 이른 시각부터 통째로 들어가다 들지 못한 첫 묶음에서 멈춘다.
  아직 오지 않은 계획 트리거 가운데 가장 이른 시각만은 앞에 묻는 대사가 없으므로 계획 400을 넘어 남은 전체만큼 넣는다. 그래도 남는 회차는 그 시각 첫 트리거의 대사가 늦은 울림으로 묻는다(ADR 0037 "받아들인 것").
  진행 중인 울림이 80을 넘으면 가장 먼 계획 회차를 밀어낸다. 회차마다 대사 뒤 서 있을 수 있는 알람 수(1이나 2)로 센다: API 31·32의 쌍, 권한 없이 남았을 수 있는 알람 시계, 다시 요청한 알람 시계 옆에 남긴 부정확 알람, 쌍의 한쪽만 온 회차의 다른 쪽.
  넘는 회차는 대기다(`deferred`, 실패 아님): 서 있던 알람은 취소하고 예약 기록을 지운다. 전달을 말하는 기록은 남긴다. 대기 계획 회차는 선 계획 회차보다 늦은 시각이므로 그 전 트리거의 대사가 제 시각 전에 채운다.
  필요 없어진 예약과 대기로 밀려난 예약을 먼저 지우고 묻는다. 그래도 거절돼 알람이 하나도 서지 못한 회차는 `FAILED`로 적고 `예약 실패`로 알리며 대사마다 다시 묻는다.
  알람 시계만 거절되고 부정확 알람이 서 있으면 `INEXACT`(제한)이다. 트리거를 바꾸려던 요청(늦은 울림, 스누즈 시각 변경)이 거절된 회차는 옛 알람과 기록이 그대로 남는다(위).
  부하 시험: `ReservationBudgetTest`(알람 600개로 30시간, PRD 6.3.2). 디버그 빌드에는 adb에서만 보낼 수 있는 시험용 수신기 `app.larmu.debug.LoadProbeReceiver`(`LOAD`·`CLEAR`·`PROBE_LIMIT`, `android.permission.DUMP`)가 있다. 릴리스에는 없다.
  전달된 예약은 그 시각이나 그 전 시각으로 다시 묻지 않는다(다른 프로세스, 재부팅·강제종료·시계를 돌린 뒤에도). 늦은 울림과 재개는 전달 기록이 아니라 원장의 울림으로 막는다: 전달은 적혔는데 울림이 없는 회차는 늦은 울림으로 묻는다(ADR 0038 결정 2). 울리고 있는 회차는 묻지 않고 예약도 그대로 둔다(`RINGING_HERE`, 쌍의 다른 알람은 예산에 1). 원장에만 울림이 남은 회차(프로세스가 끝남)는 마감까지 재개로 다시 묻는다(아래 울림).
  스누즈로 다시 요청한 뒤에 도착한 앞 시각의 트리거는 시각이 달라 새 예약에 적히지 않는다.
  제한 표시는 원장에 적힌 방식으로 정한다: 알람 시계 없이 부정확 알람만 서 있는 회차(권한이 없거나, 검사는 통과했는데 알람 시계가 거절된 것). 편집 뒤, 앱이 앞에 올 때(`MainActivity.onStart`), 트리거 뒤(묶어서, 아래), 울림에 답한 뒤 돈다. 부팅·시간 변경·권한 변화·주기 대사는 2부 2단계 뒷부분.
- 예약(`AndroidOsAlarms`): 알람 하나를 요청하거나 취소하는 호출이고 다른 쪽 알람은 건드리지 않는다. 알람 시계는 `setAlarmClock`, 부정확 알람은 `setAndAllowWhileIdle`(ADR 0016). 어느 것을 언제 묻는지는 `AlarmEngine`이 정한다. PendingIntent는 회차마다 요청 방식별로 하나씩이다: 알람 시계는 옛 앱과 같은 식별, 부정확 알람은 요청 코드만 다르다(아래 표, ADR 0035).
  요청이 거절되면 결과(`NOT_ALLOWED`: 정확 권한 없음, `REFUSED`: 한도 등)로 돌려주고, 그 요청 때문에 새로 생긴 PendingIntent는 지운다(없는 알람이 있는 것처럼 보이지 않게). 취소(`disarm`)는 둘 다 지운다. 실패하면 저장은 남기고 `예약 실패`로 알린다.
  PendingIntent가 이미 있으면 그것으로 먼저 요청하고, 받아들여진 뒤에만 extras(`kind`·`at`)를 새 트리거로 고쳐 쓴다. 거절된 교체는 갖고 있던 알람도, 그 트리거가 싣고 올 내용도 바꾸지 않는다.
- 트리거(`AlarmReceiver`, ADR 0038): 수신기는 회차 ID와 요청 시각(extra `at`)을 `RingController`에 넘기고 끝낸다(`goAsync`). `AlarmEngine.onTrigger`가 그 회차의 알람 하나만 읽는다.
  - 울릴지는 받은 때로 판정한다(`receivedAt`, ADR 0040 결정 6). 수신기는 트리거를 손(`Arrivals`, 프로세스 메모리)에 먼저 넣고 그다음 시각을 읽는다. 돌고 있던 대사가 알람 코어를 몇 초 붙잡아도 창이 그만큼 닫히지 않는다. 손에 트리거가 있으면 새 대사는 시작하지 않는다. 기다려야 하는 트리거는 방송을 먼저 마쳐(`TRIGGER_WAITING`) 뒤 트리거가 바로 닿게 한다.
  - 대사는 손에 트리거가 있는 회차를 건드리지 않는다(`LEFT_TO_TRIGGER`, ADR 0040 결정 7): 적지도, 묻지도, 취소하지도 않고 예약은 남겨 예산에 센다. 판정할 때와 묻기 직전에 본다. 대사가 원장을 읽는 동안 받은 트리거의 회차를 그 뒤의 시계로 놓침으로 닫지 않는다.
  - 울림의 끝은 처리한 때로 본다. 끝났으면 아무것도 시작하지 않는다(`RING_OVER`: 마감이 지나도록 기다린 재개 트리거 등). 엔진은 적기 전과 뒤에, 컨트롤러는 울리기 직전에 본다. 컨트롤러에서 끝난 울림은 울림 목록에서 먼저 빼고 시간 초과를 적는다.
    엔진이 시작한 울림은 알람 코어를 놓기 전에 울림 목록(`ActiveRings`)에 오른다. 그래서 함께 기다리던 쌍의 다른 알람은 울리고 있는 것으로 본다.
  - 그 시각으로 요청한 예약에 전달 시각(`delivered_at`)을 적는다. 한 회차에 트리거가 두 번 올 수 있다(쌍, 곁에 더한 부정확 알람). 전달, 판정, 그 트리거가 시작한 울림은 한 트랜잭션이다. 그 사이에 프로세스가 끝나면 아무것도 남지 않고, 대사가 늦은 울림을 묻는다.
  - 울릴지는 트리거가 싣고 온 종류·시각이 아니라 회차의 지금 상태로 정한다(`Reconciler`): 늦은 울림이 맞으면(제 시각이나 스누즈 끝이 지났고 늦은 울림 창 안) 새 울림이다. 그 울림(`RingStarted`)을 울리기 전에 원장에 적고, 그 회차에서 트리거 시각이 지금 이전인 예약도 전달로 적는다(`markDue`: extras가 대체된 알람의 것이어도). 그 뒤 판정은 재개·시간 초과라서 같은 회차의 새 늦은 울림은 다시 묻지 않는다.
  - 원장에 울림이 있고 이 프로세스가 울리고 있지 않으면 같은 울림을 다시 울린다(재개). 울리고 있으면 아무것도 하지 않는다(쌍의 다른 쪽). 그 밖(스누즈 중, 꺼진 알람, 아직 시각 전)은 울리지 않는다(`TRIGGER_NO_RING`, 판정 이름).
  - 전체 대사는 트리거마다 하지 않는다(`Reconciles`): 첫 요청 1초 뒤에 한 번, 그사이의 요청을 모두 모아 돈다. 같은 시각 트리거 100개도 하나에 몇 밀리초씩 처리되고, 트리거는 대사를 한 번 넘게 기다리지 않는다(2부 1단계 부하 시험에서 트리거마다 약 1초 걸린 대사가 뒤 트리거를 1분 넘게 붙잡아 늦은 울림을 다시 물었다).
    대사가 시각이 지났는데 아직 올 수 있는 알람을 두면 그 판정이 바뀌는 첫 때(`recheckAt`)를 알리고, `Reconciles`가 프로세스 안에서 그때 다시 돈다(`RECHECK`, ADR 0038 결정 10). 울림 창 끝 가까이에서는 그때가 `lastWait`을 넘지 않는다.
  - 판정 전체는 무작위 모델 시험(`ReservationModelTest`)이 지킨다: 가짜 AlarmManager(받은 때부터 5초, `SLACK`보다 긴 자기 지연, 한도, 강제종료, 재부팅, 권한 회수)와 아무 때나 끝나는 프로세스, 울림 창 끝 가까운 열기·닫힘·끊김을 시드마다 돌려, 두 번 울림, 끝난 울림 울리기, 기한 안 울림(고장 뒤 판정할 기회가 있었던 것), 제때 받은 트리거가 울리지 않음, 살아 있는 알람 시계 밀기를 본다.
    프로세스 안은 동시에 돈다(ADR 0040 결정 7): 대사가 원장을 읽고 쓰는 동안 트리거가 닿고, 기다리는 트리거는 방송을 먼저 마치며, 쌍의 두 알람이 함께 기다린다. 복구 방송(재부팅·업데이트 뒤 WorkManager 작업)과 주기 대사도 돈다.
    재부팅의 일부는 한동안 잠긴 채 있다(ADR 0041): 잠금 중 복구 job, 사본으로 판정하는 트리거와 답, 잠금 해제 뒤 합치기가 같은 검사를 받고, 재부팅 때 사본이 마지막 대사가 남긴 회차를 모두 담는지도 본다. 사본 저장소는 가끔, 또는 한동안 실패하고(교체 안 됨, 다시 읽기 오류, 읽기 오류), 재부팅 때 사본이 깨져 있기도 하다(바뀌지 않는 사건, 버전 0, 자기 ID가 아닌 회차, 원장에 없는 알람의 회차). 읽지 못한 사본을 덮는지, 받지 않은 쓰기를 2분 안에 다시 쓰는지, 답한 울림이 되돌아가는지, 잠금 해제 때 합치지 않은 사본의 읽기가 몇 번 실패한 뒤 합치기 전 쓰기가 그 사본을 덮는지도 본다. `LARMU_MODEL_SEEDS`·`LARMU_MODEL_SEED`·`LARMU_MODEL_ALL`(변이 시험: 모든 시드를 돌리고 실패 수를 알림).
  - Direct Boot(ADR 0041, PRD 6.3.7): 첫 잠금 해제 전에는 원장과 알람(CE 저장소)을 읽지 못한다. 그동안 알람 코어는 DE 저장소의 사본 하나(`alarm-direct-boot-v1.json`, `AtomicFile`)를 원장으로 읽고, 같은 판정을 pinned로 돌린다(새 회차를 만들지 않고 계획 밖이라고 취소하지 않음).
    사본은 CE 대사가 끝날 때마다 원장에서 새로 쓴다(묻거나 대기로 둔 회차, 울리고 있는 회차, 손에 맡긴 회차, 그 예약, 알람마다 울리는 방식. 제목·규칙 없음). 트리거·답·시간 초과는 그 원장 트랜잭션 안에서 사본도 고쳐 써서, 원장이 커밋한 울림은 사본에 이미 있다.
    잠금 중 트리거도 같은 손과 알람 코어로 판정하고(받은 때로 판정, 끝은 처리한 때, 울림 목록은 알람 코어 안에서, ADR 0040 결정 8), 울림에는 제목이 없다. 잠금 해제를 처음 본 호출이 잠금 중에 쓴 것(울림, 답, 시간 초과, 놓침, 예약과 전달, 감시 작업의 부팅)을 원장에 한 트랜잭션으로 합치고, 상태가 받는 사건만 더해 다시 합쳐도 두 번 더하지 않는다. 그 뒤 울림은 제목을 받는다.
    쓰기는 다시 읽어 같을 때만 확인된 것이다(`AtomicFile`은 이름 바꾸기 실패를 로그만 남김). 확인되지 않으면(교체 안 됨, 다시 읽기 오류) 메모리는 되돌리지 않고 그 자리에서 세 번까지 쓴다. 그래도 안 되면 재확인으로 5초 뒤, 그다음은 실패가 이어진 시간만큼(1분까지) 뒤에 대사를 걸어 통째로 다시 쓴다(ADR 0041 결정 2). 읽고 바꾸지 못하는 사본(JSON이 아님, 버전, 바뀌지 않는 사건·예약·설정, 회차가 아닌 회차)은 빈 사본으로 보고 `alarm-direct-boot-v1.json.broken`으로 격리한다. 잠금 중이면 그 부팅은 잠금 해제까지 울리지 않고, 잠금 해제 뒤에는 원장으로 복구한다. 읽지 못한 사본(입출력 오류, 있는데 열리지 않는 파일)은 모르는 사본이라 덮지 않는다. 잠금 중에는 그 호출이 실패하고(트리거는 fail-open, 대사는 다시 돈다), 잠금 해제 뒤에는 합치기를 미룬다. 그 뒤 읽은 합치지 않은 사본은 합치거나 포기할 때까지 아무것도 덮지 않고, 곧바로 건 재확인 대사가 먼저 합친다(3차 리뷰). 합치기는 원장과 맞는 것만 넣고(원장에 없는 알람의 회차는 버림), 두 번 이어서 실패하면 사본을 포기한다.
- 복구(ADR 0040, PRD 6.3.6·6.3.7·6.3.9): 대사를 부르는 곳은 편집, 앱 시작(`MainActivity.onStart`), 트리거·답(묶음), 재확인, 그리고 아래 둘이다. 모두 같은 `reconcileAll`이고 판정은 같다(ADR 0038 결정 10).
  - 복구 수신기(`app.larmu.engine.RecoveryReceiver`, 옛 이름): `BOOT_COMPLETED`(잠금 해제 뒤 옴), `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_SET`, `TIMEZONE_CHANGED`, `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`(API 31+, 허용될 때만 옴).
    잠금 해제 뒤면 대사를 WorkManager 작업(`ReconcileWorker`, 원인 입력, 태그 `larmu.recover`, API 31+ expedited)으로 넘기고, 작업이 적히면 방송을 마친다. WorkManager가 프로세스 안에서 곧바로 돌리고 그 job이 끝날 때까지 프로세스를 붙잡는다. WorkManager가 실패하면 프로세스 안 묶음으로 돈다. 방송을 대사 끝까지 붙잡으면 그 뒤 트리거가 같은 프로세스의 방송 대기열에서 기다렸다(2-2b-1 첫 리뷰). 예약만 한다. 지금 울려야 할 회차는 대사가 늦은 울림으로 묻고 그 트리거가 울림 FGS를 시작한다. 첫 잠금 해제 전에는 WorkManager 대신 자체 JobScheduler job(`LockedReconcileService`, directBootAware, ID `0x4C41524E`, API 31+ expedited)으로 넘기고, 그 대사는 사본을 읽는다(ADR 0041). `USER_UNLOCKED`는 실행 중 등록한 수신기에만 와서 매니페스트에 넣지 않는다.
  - 주기 대사(`app.larmu.engine.ReconcileWorker`, 고유 작업 `larmu.reconcile`, 둘 다 옛 이름): 15분마다(첫 실행도 15분 뒤), 이미 있으면 그대로(`KEEP`), 실패하면 WorkManager 백오프. 앱 시작과 복구 수신기가 예약한다. OS가 늦출 수 있고 정시를 맡지 않는다. 트리거가 없을 때 대기 회차(ADR 0037), 끊긴 울림의 재개, 프로세스와 함께 사라진 재확인을 채운다.
    WorkManager는 데이터베이스가 자격 증명 암호화 저장소에 있어 첫 잠금 해제 뒤 필요할 때 시작한다: 매니페스트에서 시작 초기화를 빼고 `LarmuApp`이 설정(Hilt 작업 팩토리, JobScheduler ID 1000~99999, 감시 작업 ID 아래)을 준다. 잠금 해제 전에는 부르지 않는다. 잠금 중에는 주기 대사가 없다(잠금 해제 뒤 `BOOT_COMPLETED`가 예약).
- 울림(ADR 0016·0038): 정확 권한이 있으면 울림 FGS 하나(`AlarmRingingService`)가 모든 울림을 맡는다. `startForegroundService` 뒤에는 늘 `startForeground`를 부르고, 유형은 API 34+ `systemExempted`(소리가 있으면 `mediaPlayback` 더함), 29~33 `mediaPlayback`(진동만이면 없음).
  권한이 없거나 FGS를 시작·전경 전환하지 못하면 제한 알림이다(울림마다 하나, 울림 방식별 채널의 소리 한 번, 마감에 저절로 사라짐). 엔진이 트리거에서 예외를 내면 한 번 울린다(fail-open: 프로세스에서 회차당 한 번, 이름·스누즈 없음, 여기서만 끔). 우리 코루틴이 취소된 것이 아닌 `CancellationException`(Room이 DB가 닫히면 던진다)도 실패로 본다.
  - 소리(`RingPlayer`, docs/sound-plan.md): 진동을 먼저 시작하고 그 뒤 오디오 포커스를 묻고 미디어를 준비한다(소리만 울림은 그동안 진동하지 않음). 포커스는 3초 동안 다시 묻고 없으면 그대로 재생한다(알람은 조용히 두지 않는다). 통화 중에는 소리가 기다린다. 플레이어는 하나이고 첫 소리 울림의 소리를 소리 울림이 다 끝날 때까지 유지한다. 번들 소리(`ui-contract/sound`, 빌드 때 `res/raw`로 복사)는 매니페스트의 램프대로 커지고, 없으면 시스템 알람음이다. `USAGE_ALARM`, 알람 음량은 바꾸지 않는다.
    소리만 울림은 소리가 들리지 않는 동안(통화 중, 알람 음량 0, 재생 실패) 진동이 대신한다. 화면이 꺼지면 진동을 다시 건다(Android 10~12L은 그때 진동을 끊는다).
  - 알림(`RingingNotifications`, 옛 채널 ID): 울림 FGS 알림은 조용한 채널이고, 울림 화면이 앞에 있으면 헤즈업 없는 채널로 옮긴다. 전체 화면 알림과 누르기로 울림 화면을 연다. 울림 알림(FGS 알림과 제한 알림)은 잠금 여부와 상관없이 알람 이름을 싣지 않는다. 제목은 늘 일반 이름(`ring.generic`)이고, 알람 이름은 울림 화면에서만 보인다(사용자 결정, 2026-12-30). 이유: Android는 사용자가 잠금 화면에서 민감한 내용을 숨겼을 때만 공개 버전을 쓴다. 기본값(모든 내용 표시)에서는 비공개 알림이 그대로 보이고, 앱이 채널에 정한 잠금 화면 공개 범위는 시스템이 지운다(redroid 확인, 2026-12-29). 그래서 공개 버전만으로는 PRD 4(잠금 화면에는 일반 이름만)를 지킬 수 없다. 비공개(`VISIBILITY_PRIVATE`)와 일반 이름만 담은 공개 버전은 그대로 둔다(옛 앱과 같음). 알림 문구(`RingingTexts`)에는 알람 이름을 꺼내는 길이 없다. 버튼은 `N분 뒤 다시`(스누즈가 남았을 때)와 `끄기`(`AlarmActionReceiver`). 버튼의 PendingIntent는 울림마다 따로다(cycle이 식별 data에 들어감). 그래서 지난 알림의 버튼은 제 cycle을 싣고 와 거절되고, 울림이 끝나면 그 버튼은 취소한다.
  - 울림 화면(`:feature:ringing`, PRD 4 울림 화면 원칙): 이름, 큰 시각, 날짜, 큰 `끄기`와 떨어진 `N분 뒤 다시`(화면 낭독은 남은 횟수까지). 함께 울리는 것은 하나씩 보이고 다음 것을 위에 적는다(`이어서 {time} {name}`). 모두 해제는 없다. 잠금 화면 위에서는 일반 이름과 `잠금 해제하면 자세히`만 보인다. 다시 잠그면 바로 가린다(`rememberHiddenByLock`): 화면이 꺼지면 잠금이 오기 전이라도 가리고, 창이 초점을 잃으면(전원 메뉴와 그 잠금 모드, 알림창, 잠금 해제 화면) 초점이 돌아와 잠금을 다시 읽을 때까지 가린다. 켜질 때, 잠금 해제(`USER_PRESENT`) 때, 시작할 때, 초점이 돌아올 때 다시 읽고, 시작된 상태에서 화면이 켜져 있는 동안 250 ms마다 읽는다(화면이 꺼지거나 멈추면 읽지 않음). 잠금을 바로 알려 주는 `addKeyguardLockedStateListener`(API 33)와 `addDeviceLockedStateListener`(API 36.1)는 `SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE`(signature·role·module) 권한이 있어야 해서 쓸 수 없다. 그래서 모든 버전에서, 화면이 켜진 채 초점도 그대로인 잠금은 250 ms 안에 가린다. 뒤로는 닫지 않는다(`ring.backBlocked`).
    앱이 앞에 있는 동안 무언가 울리면 앱이 울림 화면을 연다(PRD 6.3.5). 아무것도 울리지 않으면 태스크째 닫는다.
  - 답: 스누즈는 알람의 스누즈 간격, 해제는 끝(멤버 reducer가 받을 때만 기록). 답은 그 사람이 본 울림(cycle)에만 닿는다: 지난 울림의 답은 거절하고(`STALE_CYCLE`) 그 뒤의 울림과 타이머는 그대로다. 거절된 답은 울림을 두고 대사도 부르지 않는다. 다만 원장이 회차를 닫았거나(`TERMINAL`), fail-open 울림이거나, 엔진이 답을 받지 못했으면(`ENGINE_FAILED`) 그 울림을 끈다. 한도·마감으로 거절된 스누즈는 울림을 그대로 두고 스누즈 버튼만 없앤다. 답하지 않은 울림은 10분(회차 마감을 넘지 않음)에 놓침으로 끝난다.
- 울림 준비(2-2b-3, PRD 4 기기 / 준비 상태, 시안 `ready`): 검사는 시안 순서로 정확한 알람, 알림, 전체 화면 알림, 알람 음량, 배터리 최적화다(방해 금지와 시험 울림은 아직 없음).
  - 상태(`Readiness`, `core:alarm` `ready/`): 정확한 알람(엔진과 같은 `exactAllowed`, API 33+는 `USE_EXACT_ALARM`이라 늘 정상) 꺼짐. 알림은 알림이 켜져 있고 울림 채널(`alarm_ringing_v1`)이 막히지 않아야 정상이고, API 33+에서 아직 묻지 않았으면 허용 필요, 그 밖은 꺼짐(필수 표시, 이유는 `app.ready.whyNotifRequired`). 전체 화면 알림은 알림이 떠야 열리므로, 권한(API 34+)이 없거나, 앱 알림이 꺼졌거나, 울림 채널이 막혔거나 중요도가 높음 미만이면 꺼짐이다(Android는 그 채널의 전체 화면 인텐트를 열지 않는다, 모든 버전). 그래서 앱 알림이 꺼지거나 울림 채널이 막히면 알림과 전체 화면 알림이 함께 꺼짐이다. 알람 음량 0이면 꺼짐. 배터리는 사용자가 배터리 사용을 제한했으면(`isBackgroundRestricted`) 제한됨, 최적화 예외가 아니면 확인 필요다. 정상이 아닌 것은 모두 확인할 것으로 센다(시안과 같음).
  - 읽기는 앞에 올 때마다 한다(`ReadinessMonitor.refresh`, 오늘과 울림 준비 화면의 resume): 시스템 설정은 결과를 알려 주지 않는다. 앱은 권한·음량·배터리 설정을 스스로 바꾸지 않는다.
  - 설정 열기(`fixIntents`, 없는 화면은 다음 것으로): 정확한 알람은 앱의 알람 및 리마인더 화면(API 31+), 알림은 앱 알림 설정, 전체 화면 알림은 앱의 전체 화면 인텐트 화면(API 34+, 없으면 알림 설정), 울림 채널 때문에 꺼진 알림·전체 화면 알림은 그 채널의 설정 화면(`ACTION_CHANNEL_NOTIFICATION_SETTINGS`, 다음은 앱 알림 설정. 권한도 없으면 권한 화면이 먼저), 앱 알림이 꺼져서 꺼진 전체 화면 알림은 알림 행과 같은 것(권한 창이나 앱 알림 설정. 권한도 없으면 권한 화면이 먼저), 음량은 소리 설정, 배터리는 앱 정보(배터리 사용), 다음은 배터리 최적화 목록. 하나도 없으면 `app.ready.noScreen`. 허용 필요인 알림은 Android의 권한 창을 띄우고, 한 번 띄운 뒤에는 꺼짐(설정 화면)이다.
  - 들어가는 곳: 오늘 머리의 방패(늘 있음, 화면 낭독은 `ready.a11yOk`·`ready.a11yIssues`), 확인할 것이 있을 때만 오늘의 띠(`ready.stripIssue`, 이름들, `ready.tapFix`), 저장 스낵바의 `울림 준비 확인`(정확 권한 없이 예약됨, 예약 실패, 이 기기의 첫 저장에 확인할 것이 있을 때 한 번. 이때 제목은 `ready.firstTitle`).
- 로그: Logcat 태그 `LarmuEngine`, 한 줄에 JSON 하나(`ARMED`, `OCCURRENCE_CANCELLED`, `DISARMED`, `RECONCILED`, `TRIGGER`, `RING_STARTED`, `AUDIO_STARTED`, `RING_ACTION` …, 회차 ID·시각·코드만, 제목 없음). `adb logcat -s LarmuEngine`.

## 계정 (R3-1, ADR [0043](../docs/adr/0043-android-account-sign-in.md), PRD 6·9·10절, FR-003·FR-004)

- 서버 API(`:core:data` `net/`): Retrofit 3 + OkHttp 5 + kotlinx-serialization. 몸체는 `server-go/internal/api/api.go`와 같은 이름·모양(시각은 서버의 UTC 문자열, 64비트 값은 10진 문자열 그대로). 앱은 모르는 멤버를 무시하고(`ApiJson.app`) 요청에 null을 쓰지 않는다. 판정은 `ApiResult` 한곳: `Ok`, 상태와 오류 코드가 있는 `Failure`(401 `SESSION_REVOKED`면 그 이유), 상태 없는 `Failure`(연결 없음, 읽을 수 없는 답). 토큰은 호출마다 `Authorization`에 넣어 어느 세션의 답인지 안다. 요청·몸체는 로그에 쓰지 않는다.
- 세션(`SessionStore`, `PrefsSessionStore`): CE `SharedPreferences` `larmu-account`, 동기 쓰기, DE에는 없음, 처음 쓸 때 연다. 세션이 다른 곳에서 끝나면 그 이유를 확인할 때까지 둔다. 설치 ID `android-<uuid>`는 `noBackupFilesDir/larmu-installation-id`에 두고, 세션은 저장할 때의 설치 ID를 함께 적어 다른 설치 ID에서 읽히면 지운다.
- 백업과 기기 간 이전: `allowBackup=false`에 더해 `res/xml/data_extraction_rules.xml`(API 31+, `cloud-backup`과 `device-transfer`)과 `res/xml/backup_rules.xml`(API 30 이하)이 앱 데이터의 모든 도메인을 뺀다(`BackupRulesTest`가 병합된 매니페스트와 규칙을 확인). Android 12 이상에서 `allowBackup=false`만으로는 기기 간 이전이 막히지 않기 때문이다. 휴대폰 이전은 전부 빼기로 확정했다(사용자 결정 2026-12-31): 로그인 없이 쓰던 로컬 알람은 새 휴대폰으로 따라가지 않고, 계정 알람은 새 휴대폰에서 로그인하면 서버에서 다시 받는다.
- 설치 ID를 `noBackupFilesDir`로 옮기기 전의 시험 빌드(R3-1 첫 리뷰 전)에서 올리면 다시 로그인해야 한다(옮기는 코드 없음, 출시 전 빌드뿐). 설치 키가 없는 기기는 재설치마다 새 기기 줄이 된다. 옛 0.2.x 앱의 설치 ID를 넘겨받는 일은 R5.
- ID 토큰(`IdTokenSource`): `GoogleIdTokens`(Credential Manager `GetGoogleIdOption`, 사람이 누를 때만 늘 계정 선택 → `FirebaseTokens.signIn`(Identity Toolkit `accounts:signInWithIdp`), Firebase Auth SDK 없음. 사람 없는 갱신은 Credential Manager가 아니라 로그인 때 받은 Firebase 갱신 토큰으로 `FirebaseTokens.refresh`(`securetoken.googleapis.com`), 같은 `user_id`일 때만), `DevIdTokens`(`:core:data`의 debug 소스셋에만, `-PlarmuDevAuth=true`일 때 `DevAuthModule`이 묶음). Google Play 서비스가 없거나 빌드에 Google 설정이 없으면 Google 로그인을 내놓지 않고 `app.login.noGoogle`을 보인다(로컬 알람은 그대로).
- 로그인(`AccountRepository.signIn`): `POST /devices`(알람 받기, 이 기기 이름, 설치 키) → 403 `ENROLLMENT_REQUIRED`면 가입(`POST /account/enroll`: `docs/legal/effective.json`의 정책 판, 계정 이름, 언어·형식·시간대·시계 형식) 뒤 같은 토큰으로 다시 → 422 `DEVICE_LIMIT_EXCEEDED`면 알람 받기 없이(`app.login.notReceiving`) → 기존 계정이면 새 세션으로 `GET /account/profile`을 읽은 뒤에 저장(그 401은 공통 판정: `SESSION_REVOKED`면 그 이유로 끝냄, 어느 401이든 저장 안 함, 답이 없으면 토큰의 이름으로 저장). 로그인마다 새 세대. 403 `ACCOUNT_DELETION_PENDING`은 `app.ended.accountDeleted`, 연결 없음은 `offline.login`, 그 밖은 `app.login.failed`. 설치 키는 옛 앱과 같은 `SHA-256("larmu-install-v1:<패키지>:<SSAID>")`라 업데이트 뒤에도 같은 기기 줄을 쓴다.
- 세션의 401(`AccountRepository.authorized`): `SESSION_REVOKED`는 갱신하지 않고 세션을 끝낸다(이유는 `app.ended.*`, 확인할 때까지). 그 밖의 401은 사람 없이 갱신(같은 계정의 ID 토큰으로 `POST /devices`, 알람 받기·이름은 서버의 것)하고 다시 묻는다.
  - 갱신은 지금 저장된 토큰마다 하나다. 그 토큰의 401들과 늦게 온 옛 토큰의 401은 돌고 있는 갱신에 합류해 결과(실패도)를 같이 쓰고, 돌고 있는 갱신은 바뀌지 않는다. 이미 갱신된 뒤에 온 옛 토큰의 401은 지금 토큰으로 다시 묻는다. 요청을 보낸 뒤에 끝난 실패는 함께 쓰고 다시 갱신하지 않는다. 취소된 갱신은 실패가 아니다(기다리던 호출은 다시 판단). 실패 기록은 토큰마다 두고, 끝난 갱신은 자기 토큰의 기록만 고친다. 기다리는 사이 세대가 바뀌었으면 다시 보내지 않고 401 `SESSION_CHANGED`.
  - 몸체를 읽지 못한 401(`UNREADABLE_RESPONSE`, 엄격 읽기)은 갱신하지 않고 그대로 돌려준다(로그인 직후 프로필도 같음).
  - 사람이 있어야만 되면(`NeedsUser`, 계정의 403) 세션을 끝내고 다시 로그인하라고 보인다(`app.ended.unknown`). 답이 없으면 세션은 그대로.
  - 갱신한 토큰으로 다시 물은 답도 401이면(그 토큰이 아직 지금 세션일 때) 같은 이유로 세션을 끝낸다. 다시 갱신해도 같은 답이고, 새 호출마다 한 번씩 갱신이 되풀이되기 때문이다(ADR 0044 결정 8).
  - 이 기기의 지금 세션이 아닌 토큰에 대한 401은 아무것도 끝내지 않는다. 갱신과 로그인은 서로 끼어들지 않고, 갱신하는 사이 세션이 끝났거나 바뀌었으면 받은 세션을 서버에서 끝낸다. Android 세션에는 `POST /sessions/refresh`가 없다(403).
- 화면(`:feature:account`, 오늘 머리의 사람 아이콘): 로그아웃 상태면 Google로 로그인(또는 그 이유), `app.legal.agree`와 약관·개인정보 처리방침 링크(ko는 한국어 페이지, 그 밖은 영어), debug의 dev 로그인. 로그인 상태면 `app.desk.signedInAs`, 가린 주소, 알람을 받지 않으면 `app.login.notReceiving`. 결과는 스낵바로 한 번(사라진 뒤 소비).
- 계약 시험(`:core:data` `src/testDebug`의 `app.larmu.core.data.contract`, CI `android contract (go)`): 가입·로그인과 프로필, 같은 설치 ID 재로그인(같은 기기, epoch+1, 이전 토큰 401), 같은 설치 키의 재설치(새 설치 ID가 같은 기기를 넘겨받음), 네 번째 알람 기기(알람 받기 없이), 모르는 토큰의 401 그 자체(엄격 읽기)와 그 갱신(같은 기기), 다른 기기의 전체 로그아웃(`SESSION_REVOKED`/`REMOTE_SIGN_OUT`로 끝남), 세션 갱신 호출 403, 오류 몸체 모양. 앱의 클라이언트로 묻고 답은 오류 몸체까지 엄격하게(`ApiJson.strict`, 모르는 멤버면 `UNREADABLE_RESPONSE`) 읽는다.
- 아직 없음: 로그아웃·기기 목록·철회 푸시(R3-5), 계정 알람 울리기(R3-2 2단계), 실시간 동기화(R3-3), 로컬 알람 옮기기(R3-4), 이 기기 이름 바꾸기.

## 계정 동기화 (R3-2 1단계, ADR [0044](../docs/adr/0044-android-account-sync-read.md), PRD 6.4·7.3)

- 계정 원장(`:core:data` `db/AccountEntities.kt`, `sync/AccountLedger.kt`): 같은 `larmu.db`의 `account_*` 표. DB는 버전 3이고(2는 R3-2 1단계, 3은 2단계 1부) R2의 버전 1부터 자동 마이그레이션으로 올린다(`LarmuDatabaseMigrationTest`, MigrationTestHelper, 스키마는 `schemas/`가 호스트 시험의 assets). 이제부터 스키마가 바뀌면 출시 전이라도 버전과 마이그레이션 시험을 더한다(R2 빌드가 기기에 깔려 있음). 원본은 서버이고 기기에서 고치지 않는다. 알람 코어의 원장(`occurrence`, `occurrence_event`)과 따로다. 주인은 (계정, 이 기기 줄)이고 다르면 통째로 지운다. 같은 기기의 새 세션은 그대로 쓴다.
- 스냅샷(`GET /sync/snapshot`)은 원장을 통째로 바꾸고 cursor를 준다. 이벤트는 종류마다 제 리비전으로 지킨다: 정의(버전 순서가 어긋나면 거부, 버전은 서버처럼 60분 창으로 정리), 툼스톤(나머지를 버리고 되살아나지 않음), 참여(그 사람 것만)·바인딩(이 기기 것만)·회차별 자기 상태, 효과(처음 것 그대로, 먼저 온 철회를 기억), 아는 그룹의 공유 토글. 마지막 작성자 이름은 두지 않는다(이벤트에 없음). 자기 상태는 Go 투영(`openOwnStates`)대로 원격 스누즈 수를 싣는다: SNOOZE_OCCURRENCE 본문의 수로 올리고, 가진 상태가 없고 본문의 회차 리비전이 0이면 NONE·0 행을 만든다. 행동이 잠근 멤버의 빈 행(NONE·0·수 0)은 스냅샷에만 오므로 두지 않는다. 원격 스누즈 수는 리비전과 따로 받은 것 가운데 가장 큰 값이고 서버 값의 하한이다: 원격 스누즈의 운반자는 명령뿐인데 Go는 만료(120초)된 명령을 빼고 cursor를 넘기므로, 늦게 읽으면 다음 자기 상태나 스냅샷까지 빠진다. 쓰는 곳은 2단계의 스누즈 한도뿐이다. 1단계는 쓰지 않으므로 하한으로 충분하고, 정확한 값은 `GET /ring-plan`으로 다시 받을 수 있다(2단계에서 검토, ADR 0044 결정 5, `RemoteSnoozeCountModelTest`, core:logic `RemoteSnoozeLowerBoundTest`).
- 동기화(`sync/AccountSync.kt`, 한 번에 하나): cursor가 없으면 스냅샷, 그다음 `GET /sync` 페이지. 이벤트는 core:logic `Wire`·`Receiver`로 읽고 검사해 통과하면 적용, 거부는 그 상태·이유로 ACK. 페이지의 적용·ACK·다음 cursor는 한 트랜잭션. 410 FULL_SYNC_REQUIRED, SYNC_FETCH_HINT, 원장이 모르는 그룹 멤버십의 메시지면 cursor를 버리고 스냅샷(한 실행에 3번까지). 응답은 물은 세션(계정, 기기 줄, epoch, 401 갱신 뒤면 갱신된 세션)이 아직 이 기기의 세션일 때만 반영하고, 아니면 버린 뒤 `SYNC_SESSION_CHANGED`로 끝낸다. 이벤트도 그 세션으로 검사한다.
- ACK(`POST /sync/acks`, 100개씩): 회차 사건은 알람 코어의 판정, 나머지는 원장의 APPLIED·STALE(세션 철회·힌트·모르는 종류는 RECEIVED). APPLIED는 알람 코어가 대사를 마칠 때까지 잡아 둔다(아래 「계정 알람과 알람 코어」). 보내기가 실패하면 남기고 계속 읽는다. 영구 거부(그 밖의 4xx)된 묶음은 버린다. 원장 계정의 세션으로만 보내고, 그사이 다른 계정이 로그인했으면 지우지 않는다.
- 시작(`MainActivity`, `AccountSync.starts`): 로그인돼 있으면 앱이 앞으로 올 때마다, 그리고 새 로그인으로 세션 세대가 바뀌면 곧바로. 갱신은 동기화를 시작하지 않는다. 다른 호출의 갱신에 응답을 버린 실행은 같은 `sync()` 안에서 한 번 더 돈다. 프로세스 범위(`@AlarmScope`)에서 돌아 화면을 떠나도 끊기지 않는다. 결과는 `LarmuEngine` 로그 `ACCOUNT_SYNC`·`ACCOUNT_SYNC_FAILED`(개수와 코드만).
- 계약 시험(`src/testDebug`의 `SyncContractTest`, CI `android contract (go)`, Robolectric): 스냅샷 뒤의 쓰기(알람 둘, 새 규칙의 편집, 참여, 이 기기 바인딩, 삭제)를 증분으로 읽은 원장이 새 스냅샷 원장과 같고 모든 이벤트가 ACK됨. 같은 시험의 쓰기에 그룹 원격 스누즈가 있다(이 사람의 폰이 울리는 동안 그룹의 다른 사람이 그룹 스누즈, 실제 다음 분을 기다림). 계약 시험은 서버의 로그인 한도(주소마다 10분에 `POST /devices` 30번, 새 계정은 두 번)에서 29번을 쓴다. 410은 CI 스크립트의 SQL 훅(`-PlarmuContractSql`)으로 `event_floor`를 올려 확인. 같은 훅으로 원격 스누즈를 만료시켜, 같은 기기의 두 번째 원장이 만료 뒤에 읽은 증분이 새 스냅샷과 수렴하는지(원격 스누즈 수만 작거나 같음, 계정 그대로) 본다. 그래서 동기화 계약 시험 둘 다 훅이 있어야 돈다. 스냅샷·페이지·ACK 답과 각 이벤트의 봉투·본문, 오류 몸체를 엄격하게 읽는다(페이지는 스냅샷으로 넘어가기 전에 전체를).
- 아직: 실시간(SSE·FCM·주기 작업, R3-3). 로그아웃 때 원장 지우기(R3-5).

## 계정 알람과 알람 코어 (R3-2 2단계 1부, ADR [0045](../docs/adr/0045-android-account-alarms-in-the-alarm-core.md))

- 선발(`:core:data` `sync/AccountAlarms.kt`): 서버 `applyStates`대로. 알람을 받는 세션이고 계정 원장이 그 세션(계정, 기기 줄)의 것일 때만. 개인은 그 사람 것, 그룹은 참여를 켜고 참여 epoch가 그룹의 지금 epoch와 같을 때. 이 기기 바인딩이 꺼지면 뺀다. 툼스톤은 계획 없이(시작한 울림만 끝까지). 읽지 못하는 규칙이면 울리지 않는다. 같은 ID의 로컬 알람이 있으면 로컬이 이긴다.
- 설정: 스누즈 길이·소리는 참여에서(쓸 수 없으면 기본값), 울림 방식은 소리. 경계 `ringableFrom`은 알람이 서버에 닿은 때와 참여를 켠 때 가운데 늦은 쪽이고, 알람 코어가 `Reconciler`에 넘긴다(로컬은 null).
- 알람 코어(`:core:alarm` `AccountBook`, `AlarmEngine`): 계정 알람을 로컬 알람 곁에 두고 같은 길로 예약·울림·사본을 지난다. 판정은 바꾸지 않았다. 회차 행(`occurrence`)에 사람과 멤버십 epoch를 적고, member reducer가 그 사람으로 판정한다.
- 회차의 주인(첫 리뷰, ADR 0045 결정 3): 회차는 ID로만 찾으므로 주인이 바뀌면 표시 사건 `OwnerChanged`를 덧붙인다(`LedgerEntry.owner`). 다른 사람이면 그 앞의 다른 사람 사건은 판정에서 빼고, 같은 사람의 새 epoch(그룹에 다시 들어옴)면 앞선 사건을 새 epoch로 옮겨 이어 간다(Go `member_states`가 그렇게 이어 감). 더 작은 epoch로는 바꾸지 않는다. 넘겨받기는 사건의 사람·epoch로, 알람 코어는 울릴 알람의 주인으로 회차를 가져온다. 같은 ID의 로컬 알람이 있으면 그 알람의 계정 사건은 적지 않는다(STALE `OTHER_OWNER`). 종료 표시(`cancelled`·`finalized`)도 주인의 것이라 주인을 바꿀 때 같은 트랜잭션에서 지우고(`LedgerStore.changeOwner`, 두 번째 리뷰) 대사가 새 주인의 상태로 다시 내린다. 알람 코어는 그 알람이 아직 울릴 수 있는 회차만 가져온다(`mayRing`: 닫히지 않았고, 다른 사람의 것이면 그 사람의 경계 `ringableFrom` 뒤이거나 앞으로 올 회차). 나머지는 앞 주인에게 두고 판정에서 빼며, 그 트리거는 울리지 않는다(`OTHER_OWNER`). 사본 합치기는 주인이 같을 때만 종료 표시를 옮긴다.
- 넘겨받기(`sync/AccountHandoff.kt`, `AlarmEngine.takeAccount`): 계정 원장이 페이지·스냅샷과 같은 트랜잭션에 인박스(`account_inbox`)로 쓴 자기 상태·효과·철회를, 알람 코어가 자기 잠금 아래(손에 트리거가 없을 때) 회차 기록으로 적는다. 알람 코어를 읽는 모든 호출(트리거, 답하기, 울림 시간 끝, 대사)이 먼저 넘겨받는다(첫 리뷰: 페이지를 커밋한 직후 프로세스가 끝나도 다음 트리거가 인박스보다 먼저 판정하지 않음). 실패하면 그 호출은 인박스를 남긴 채 이어 가고, 동기화의 대사(`takeAccount`)만 실패한다. 그때 트리거는 울림을 시작하기 전에 그 회차에 기다리는 사건을 쓰지 않고 적용해 보고(`AccountHandoff.dismisses`), 해제면 울리지 않는다(`DISMISSAL_WAITING`, 두 번째 리뷰). 해제가 아니면 원장대로, 읽지 못하면 울린다(`ACCOUNT_NOT_READ`, fail-open). 없는 회차는 그 알람 계획에서 ID로 찾아(지금−2시간~+49시간) 만든다. 효과는 그때의 동의로 판정하고 그 동의를 함께 적는다. 거부된 효과도 수 때문에 한 번 적는다. 사건 내용은 `occurrence_event.payload`(JSON). 첫 잠금 해제 전에는 넘겨받지 않는다.
- ACK: 회차 명령·MEMBER_STATE_CHANGED·REMOTE_EFFECT_REVOKED는 알람 코어 판정(APPLIED와 봉투의 `aggregateRevision`, 거부는 STALE과 이유). APPLIED는 `held`로 쌓았다가 알람 코어가 대사를 마치면 푼다. ACK는 서버 이벤트 ID만 쓴다(철회의 회차 기록 ID "이벤트:효과"는 넘겨받을 때 만듦). 서버가 무시한 ACK 수는 `SyncResult.Done.ignored`. 동기화가 스냅샷·페이지 뒤와 ACK를 보내기 전에 알람 코어를 부른다(`AccountCore`).
- 사본: 회차의 사람·epoch와 계정 사건의 payload를 담는다(제목·규칙은 없음). 합치기의 "원장에 있는 알람"에 계정 알람도 든다.
- DB 2→3(`LarmuDatabase.ReadAccountAgain`): 버전 2가 읽은 자기 상태·효과는 알람 코어에 간 적이 없다. 마이그레이션은 표시(`engine_state` `hand_over_account`)만 쓰고 계정 cursor를 비운다. 알람 코어의 첫 호출이 넘겨받기 전에 계정 원장의 자기 상태·효과를 스냅샷과 같은 사건(같은 ID)으로 인박스에 넣고 표시를 지운다(`AccountHandoff.handOver`, 두 번째 리뷰): 스냅샷 전이나 오프라인에도 버전 2가 받은 해제가 첫 트리거부터 선다.
- 원격 스누즈 수: 하한 그대로(ADR 0044 결정 5). ring-plan으로 다시 받지 않는다(ADR 0045 결정 7).
- 시험: `AccountAlarmsTest`, `AccountHandoffTest`(종료 표시와 주인, 업데이트 뒤 넘기기, 기다리는 해제 읽기), `LedgerEntryOwnerTest`(주인 바뀜), `MemberEventPayloadsTest`, `AccountLedgerTest`(인박스와 ACK), `AccountSyncTest`(APPLIED), `LarmuDatabaseMigrationTest`(1→3, 2→3과 cursor 비움·넘기기 표시), `:core:alarm` `AccountRingTest`(재시작 뒤 트리거가 먼저 넘겨받음, 주인 가져오기와 종료 표시, 경계 전 회차, 넘겨받기에 실패한 트리거), `DirectBootTest`(계정 회차의 사본과 합치기, 다른 주인의 종료 표시는 옮기지 않음).
- 아직(2부): 오늘 화면 표시, 스냅샷 뒤 알람 적용 보고(`alarms`), 원격 상태·효과나 선발에서 빠져 끝난 울림 멈추기, 계약 시험 추가(로그인 여유 1이라 서버 재시작으로 묶음 나눔). 계정 알람에 이 기기에서 한 행동을 서버로 보내기는 R3-4.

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

| 종류 | 옛 이름 | 지금(R2 2부) |
|---|---|---|
| Application | `app.larmu.LarmuApp` | 같은 이름 |
| 런처 Activity | `app.larmu.MainActivity`(App Links `https://larmu.app/invite`·`/pair`, `autoVerify`) | 같은 이름, App Links 없음 |
| 울림 Activity | `app.larmu.engine.AlarmActivity`(directBootAware, showWhenLocked, turnScreenOn) | 같은 이름(R2 2부, `:feature:ringing`) |
| 수신기 | `app.larmu.engine.AlarmReceiver`(예약 트리거), `app.larmu.engine.AlarmActionReceiver`(알림 행동), `app.larmu.engine.RecoveryReceiver`(BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, USER_UNLOCKED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED, SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED), 모두 directBootAware | `AlarmReceiver`(R2 1부)·`AlarmActionReceiver`(R2 2부) 같은 이름(`:core:alarm`). `RecoveryReceiver`(2-2b-1) 같은 이름, USER_UNLOCKED는 뺌(매니페스트 수신기에 오지 않음) |
| 서비스 | `app.larmu.engine.AlarmRingingService`(FGS `systemExempted\|mediaPlayback`, directBootAware), `app.larmu.net.LarmuMessagingService`(FCM) | `AlarmRingingService` 같은 이름(R2 2부, `:core:alarm`). FCM은 R3 |
| 예약 PendingIntent | `AlarmReceiver`, action `app.larmu.action.ALARM_TRIGGER`, data `larmu://occurrence/<occurrenceId>`, requestCode 0, `FLAG_IMMUTABLE`(extras `kind`·`alarmId`는 식별에 안 들어감). 정확·부정확 예약이 같은 식별을 썼다. 알림 행동은 action `app.larmu.action.ALARM_ACTION` | 알람 시계는 같은 식별, 부정확 알람은 requestCode 2(ADR 0035, extras에 요청 시각 `at` 추가, R2 1부, `AndroidOsAlarmsTest`). 옛 앱의 부정확 예약(requestCode 0)은 새 앱이 그 회차를 요청하거나 취소할 때 함께 지워진다. 알림 행동은 같은 action, data `larmu://action/<SNOOZE\|DISMISS>/<occurrenceId>/<cycleId>`(R2 2부, cycle을 식별에 넣음. 옛 앱의 data는 cycle 조각이 없고 cycle을 extra로 실었다. 새 수신기는 그것도 읽는다) |
| WorkManager | 작업 클래스 `app.larmu.engine.ReconcileWorker`(고유 `larmu.reconcile`, 주기), `app.larmu.net.AccountSyncWorker`(`larmu.account-sync`), `app.larmu.net.ActionSendWorker`(`larmu.action-send`, `larmu.report-send`) | `app.larmu.engine.ReconcileWorker`와 `larmu.reconcile`은 같은 이름(2-2b-1, 주기 대사). 나머지 둘은 없음: 클래스가 없으면 WorkManager가 그 작업을 실패시키므로 같은 이름으로 두거나(R3) 고유 이름으로 취소한다(R5) |
| 알림 채널 | `alarm_ringing_v1`, `alarm_ringing_shown_v1`, `alarm_limited_v1`, `alarm_limited_sound_v1`, `alarm_limited_vibrate_v1` | 같은 ID(R2 2부, 사용자가 바꾼 소리·중요도 유지). 이름은 옛 앱 문구(`:feature:ringing` `res/values*`) |
| 권한 | INTERNET, ACCESS_NETWORK_STATE, SCHEDULE_EXACT_ALARM(maxSdk 32), USE_EXACT_ALARM, USE_FULL_SCREEN_INTENT, FOREGROUND_SERVICE(+SYSTEM_EXEMPTED, MEDIA_PLAYBACK), RECEIVE_BOOT_COMPLETED, POST_NOTIFICATIONS, VIBRATE, WAKE_LOCK, CAMERA(카메라 기능 선택) | R2 1부: SCHEDULE_EXACT_ALARM(maxSdk 32), USE_EXACT_ALARM, RECEIVE_BOOT_COMPLETED, WAKE_LOCK. R2 2부: VIBRATE, POST_NOTIFICATIONS, USE_FULL_SCREEN_INTENT, FOREGROUND_SERVICE(+SYSTEM_EXEMPTED, MEDIA_PLAYBACK). R3-1: INTERNET(`:core:data`). 나머지(ACCESS_NETWORK_STATE, CAMERA)는 쓰는 단계에서(R5 전에 옛 목록과 같게) |

가져올 저장소(R5, 지우지 않고 읽기 전용): CE `ledger.db`(SQLDelight 원장), DE `files/engine-direct-boot.json`(AtomicFile, 새 앱의 사본은 이름과 모양이 다른 `alarm-direct-boot-v1.json`), SharedPreferences `larmu.session`(세션·설치 ID), `larmu.app_settings`, DE `larmu.prefs`, `larmu.push`, `larmu.memberships`, `larmu.devicename`, `larmu.account-sync`, `larmu.opt_outs`, `larmu.test_rings`.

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
| Room(`room-runtime`·`room-ktx`·`room-compiler`·Gradle 플러그인) | 2.8.5 | R2에 더함(2026-12-21 최신 안정판). KSP로 처리, 스키마 내보내기는 `androidx.room` 플러그인. `withTransaction`·`Flow` 쿼리 |
| kotlinx-coroutines-test | 1.11.0 | R2에 더함(최신 안정판, 1.12는 rc). `runTest` |
| AndroidX Test core | 1.7.0 | R2에 더함(최신 안정판). Robolectric 시험의 `ApplicationProvider` |
| WorkManager(`work-runtime`·`work-testing`) | 2.12.0 | R2 2부 2-2b-1에 더함(2026-12-29 최신 안정판). 최소 compileSdk 35, Room 2.7 이상(2.8.5로 해석). `CoroutineWorker`는 `work-runtime`에 있다 |
| AndroidX Hilt(`hilt-work`·`hilt-compiler`) | 1.4.0 | 같은 날 더함. 위 `hilt-lifecycle-viewmodel-compose`와 같은 버전(최신 안정판). `@HiltWorker`, `HiltWorkerFactory` |
| Retrofit(`retrofit`·`converter-kotlinx-serialization`) | 3.0.0 | R3-1에 더함(2026-12-30 최신 안정판). kotlinx-serialization 변환기가 Retrofit에 들어 있다. `suspend` + `Response<T>`, `Unit` 몸체 |
| OkHttp(`okhttp`, 시험 `mockwebserver3`) | 5.5.1 | 같은 날 최신 안정판. Retrofit 3.0.0은 OkHttp 4.12를 요구하고 5는 그 이진 호환 후속판이라 5.5.1로 해석된다(`:app:dependencyInsight`) |
| Credential Manager(`credentials`·`credentials-play-services-auth`) | 1.6.0 | 같은 날 최신 안정판(1.7.0은 alpha). Google 로그인 |
| Google ID(`googleid`) | 1.2.1 | 같은 날 최신. `GetGoogleIdOption`, `GoogleIdTokenCredential` |
| kotlinx-coroutines-core | 1.11.0 | `:core:data`가 직접 쓴다(같은 버전). R3-1 뒤에도 의존성이 요구하는 `kotlin-stdlib`의 가장 높은 판은 2.4.10이라 Kotlin 2.4.21이 충족한다 |
