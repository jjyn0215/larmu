# shared/fixtures SPEC

알람 로직을 따로 구현하는 모든 구현(Go 서버, 새 Android Kotlin, Swift `LarmuKit`, 데스크톱 TS, 동결된 Kotlin `shared`)이 같은 fixture를 같은 뜻으로 읽게 하는 언어 중립 명세다([ADR 0031](../../docs/adr/0031-native-apps-with-per-platform-logic.md), [native-migration-plan](../../docs/native-migration-plan.md) 3절).
근거는 지금 Kotlin 러너(`shared/conformance`)와 `shared/src/commonMain`의 동작이며, fixture가 판정하지 않는 구현 세부는 규칙으로 올리지 않았다. 정하지 못한 것은 **미정**으로 표시하고 8절에 모았다.

- "해야 한다"는 모든 러너·구현의 필수 규칙, "권장"은 어겨도 판정은 통과하지만 따르는 편이 좋은 것이다.
- PRD는 [PRD-SRS](../../docs/PRD-SRS.md)의 절 번호다(3.1 행동 정책, 6.3 시간 계약, 6.4 동기화·충돌, 7.1 엔티티, 7.3 메시지).
- 기대값 출처(손계산·`tools/reference.py`·외부 API)는 [README](README.md) 표에 있다.

## 1. 파일 구성

| 경로 | 뜻 |
|---|---|
| `<suite>.json` (최상위) | **스위트** 하나. 파일 이름(lowerCamelCase)이 스위트 이름이다. 최상위 `*.json`은 모두 스위트다 |
| `data/*.json` | 스위트가 경로로 가리키는 언어 중립 데이터 표(지금은 `data/zone-coordinates.json`). 구현이 런타임 표를 이 파일에서 만들어도 된다 |
| `tools/reference.py` | Kotlin과 따로 쓴 Python 참조 구현. 생성 대상 스위트를 다시 쓰고 `wallTimeToUtc`, `memberReducer`의 `serverView`와 serverState만으로 된 시나리오를 재검사한다 |
| `tools/lint.py` | 이 SPEC의 표기 규칙(2절), 스위트별 섹션 목록(아래), 모든 러너 매니페스트(7절)를 검사한다 |
| `SPEC.md`, `README.md` | 이 명세, 스위트 목록과 기대값 출처 |

스위트 안의 구조:

- **매개변수**: 최상위 키 중 값이 문자열·숫자·불리언·null인 것(`alarm`, `plannedAt`, `toleranceMinutes` …). 스위트 전체가 쓰는 입력이나 상수다.
  값이 `data/`로 시작하는 문자열이면 fixture 디렉터리 기준 데이터 파일 경로다.
- **섹션**: 최상위 키 중 값이 배열이나 객체인 것(`cases`, `scenarios`, `policy`, `fanOut` …). 스위트마다 섹션 이름과 종류(배열·객체)는 이 문서의 해당 절이 정하고, `tools/lint.py`의 `SECTIONS`가 같은 목록을 갖는다.
  목록에 없는 섹션, 빠진 섹션, 빈 섹션(빈 배열·빈 객체)은 lint가 거부하고 러너도 실패한다(7.1). 섹션 안에서 판정할 항목을 담는 목록(`steps`, `cases`, `runs`, `views`, `ops`, `valid`, `invalid`)도 비어 있으면 lint가 거부한다(`tools/lint.py` `NONEMPTY`). 섹션을 더하려면 이 문서, `SECTIONS`, 모든 러너를 같은 변경에서 고친다. 매니페스트는 섹션 단위로 적용을 나눌 수 있다(7절).
- `description`(최상위), `name`, `note`는 사람이 읽는 설명과 케이스 이름이다. 판정에 쓰지 않는다. 러너는 실패를 `스위트/케이스 이름` 경로로 알린다.

## 2. 공통 표기와 규칙

### 2.1 JSON

UTF-8 JSON이다. 러너는 파일을 바이트 그대로 UTF-8로 읽어야 하고, fixture 문자열을 코드 템플릿이나 이스케이프 처리에 통과시키면 안 된다(`stringEscaping`이 확인한다).
객체 키 순서는 뜻이 없다. 배열 순서는 기대값 목록일 때 뜻이 있다(스위트마다 적는다).

### 2.2 값의 표기

아래 표의 키는 모든 스위트에서 같은 표기를 쓴다(예외는 두 표기를 적은 `weekdays`와 8절의 `draft` `status`). `tools/lint.py`가 64비트·32비트 정수와 instant 키를 검사한다.

| 종류 | JSON 표기 | 키 |
|---|---|---|
| 64비트 정수 | **decimal string**, `0\|[1-9][0-9]*`(부호·앞자리 0·지수 없음, 2^63−1 이하), 없음은 `null` | `version`, `scheduleVersion`, `revision`, `membershipEpoch`, `currentMembershipEpoch`, `targetConsentEpoch`, `dismissConsentEpoch`, `snoozeConsentEpoch`, `epoch`, `current`, `incoming`, `actionRevision`, `baseMemberRevision`, `baseRevision`, `currentRevision`, `expectedRevision`, `grantBase`, `cursor`, `sessionEpoch`, `aggregateRevision`, `eventSeq`, `memberStateRevision`, 스칼라 배열 `versions`, 객체 `membershipEpochs`의 값 |
| 32비트 정수(횟수·분·바이트·HTTP 상태) | JSON 정수, 없음은 `null` | `snoozeMinutes`, `ownSnoozeCount`, `remoteSnoozeCount`, `snoozeCount`, `totalSnoozeCount`, `hiddenCount`, `canSnooze`, `count`, `times`, `bytes`, `fcmBytes`, `hintBytes`, `toleranceMinutes`, `inactiveAfterDays`, `schemaVersion`, `planAlgorithmVersion`, `draft`의 `status` |
| 실수 | JSON 수 | `lat`, `lon` |
| instant | RFC 3339 문자열(2.3) | `plannedAt`, `effectiveAt`, `deletedAt`, `now`, `at`, `from`, `until`, `after`, `expiresAt`, `snoozeUntil` 등 `…At`·`…Until` |
| 날짜 | `YYYY-MM-DD` | `startDate`, `endDate`, `date`, `localDate` |
| 벽시계 시각 | `HH:MM`(분 단위, 00:00~23:59) | `localTime`, `time` |
| 벽시계 일시 | `YYYY-MM-DDTHH:MM[:SS]`(시간대 없음) | `local`, `sunTimes`의 `sunrise`·`sunset`, `display`의 값 |
| 시간대 | IANA 이름(`Asia/Seoul`) | `zone`, `zoneId`, `display` |
| UUID | 소문자 하이픈 36자. 대문자 입력은 `occurrenceId`에서 정규화를 시험할 때만 | `alarmId`, `userId`, `occurrenceId`, `effectId` … |
| enum | 대문자 문자열, 이름은 wire 프로토콜과 같다 | `DISMISS`, `SNOOZE`, `SELF_DEVICES`, `CONSENTED_GROUP`, `APPLIED` … |
| 요일 | 이름 배열 `["MON",…,"SUN"]`(`plan`·`reconcile`) 또는 비트셋 정수(`merge`, wire): bit0=MON … bit6=SUN, 0=일회성, 127=매일 | `weekdays` |
| 불투명 ID | 아무 문자열. 같음만 비교한다 | `eventId`, `actionId`(memberReducer·snoozeGate), `cycleId`, `key`, `requestHash` |

FCM data 맵(`fcmData`, `fcmWithUnknownKey`)은 FCM 정의대로 모든 값이 문자열이라 이 표의 예외다.
64비트 값을 decimal string으로 두는 까닭은 JS·Swift의 엄격한 디코더에서도 정밀도와 타입이 흔들리지 않게 하려는 것이다(`occurrenceId`에 2^53+1 버전이 있다). lint가 CI에서 섞인 표기를 막으므로 러너는 64비트 키를 decimal string으로만 읽으면 된다(Kotlin 러너는 수를 거부한다).

### 2.3 instant

- **입력**: RFC 3339. 오프셋(`+09:00`)과 소수 초(최대 9자리)를 받아야 하고 같은 순간으로 읽는다. 비교는 전체 정밀도로 한다.
- **기대값 표기**(렌더 문자열 안의 instant 포함): UTC `YYYY-MM-DDTHH:MM:SSZ`. 소수 초가 있으면 밀리초로 나누어떨어질 때 `.SSS`, 아니면 `.SSSSSSSSS`(9자리).
  예: `…22:00:00.5Z` → `…22:00:00.500Z`, `…22:00:00.000001Z` → `…22:00:00.000001000Z`(`protocol` `instants`). 밀리초만 다루는 플랫폼 시간 타입(JS `Date`)으로는 통과할 수 없다.
- 분 단위 연산(`+5분`)과 밀리초 연산(`effectiveAt + 1ms`)이 있다.

### 2.4 벽시계 → instant (PRD 6.3.8)

고정 IANA 시간대에서 날짜+시각을 instant로 바꾸는 규칙. `wallTimeToUtc`·`plan`·`reconcile`·`sunTimes`가 모두 이 규칙을 쓴다.

1. 그 벽시계가 한 번 있으면 그 순간.
2. **틈(DST 시작 등으로 없는 시각)**: 틈의 길이만큼 뒤로 민다. 전이 직전 오프셋으로 해석한 것과 같다(`America/Los_Angeles` 2026-03-08 02:30 → 10:30Z = 03:30 PDT).
3. **겹침(두 번 있는 시각)**: 먼저 오는 순간(전이 직전 오프셋, 2026-11-01 01:30 → 08:30Z PDT).
4. 날짜 전체가 없는 경우(`Pacific/Apia` 2011-12-30)도 2를 따른다. 그날 07:00은 다음 날 07:00과 같은 순간이 된다.

Python `zoneinfo`의 `fold=0`, java.time `ZonedDateTime.of`, JS Temporal `disambiguation: "compatible"`과 같다. Go `time.Date`는 틈·겹침에서 어느 쪽을 고를지 보장하지 않으므로 직접 구현해야 한다.
판정은 러너가 도는 환경의 tzdb로 한다. 단말 tzdb 판정은 실기기에서 따로 한다(native-migration-plan 3.4-5). fixture가 가정하는 tzdata 버전은 **미정**(8절).

### 2.5 판정 공통

- **단계 배열**(`steps`): 차례대로 적용한다. `{"check": {...}}` 단계는 상태를 바꾸지 않고, 적힌 키만 그 시점 상태와 비교한다. 연산 단계의 `expect`는 결과, `reason`은 적혀 있을 때만 비교한다.
- **실패 기대**: `expect: "ERROR"`, `expected.error: true`, `invalid` 목록은 연산이 오류(잘못된 입력이나 전제 조건 위반)로 거부(예외나 오류 결과)되어야 한다는 뜻이다. 이렇게 거부된 연산은 상태를 바꾸지 않는다.
  아래 결과 enum의 `REJECTED`는 오류가 아니라 판정 결과이고, 상태에 흔적을 남길지는 스위트 규칙이 정한다(예: memberReducer는 거부한 effect도 기록해 그 `snoozeCount`가 `totalSnoozeCount`를 올린다, 4.2).
- **렌더 문자열**: 일부 기대값은 여러 값을 공백이나 `|`로 이은 문자열이다(스위트마다 형식을 적는다). 없는 값은 `null`로 쓰고 instant는 2.3 표기다.
- **기본값**: fixture가 생략한 입력 필드는 스위트마다 적은 기본값을 쓴다. 여러 epoch 필드는 **키 없음**(기본값)과 **`null`**(값 없음)을 구별한다.
- **오차**: `sunTimes`만 허용 오차가 있다(±`toleranceMinutes`분, 좌표 ±1e-6°). 나머지는 정확히 같아야 한다.
- **결과 enum**: reducer의 결과는 `APPLIED`(반영), `DUPLICATE`(이미 반영, 멱등), `STALE`(낡음, 버림), `REJECTED`(거부, `reason`에 이유)다.

### 2.6 공통 상수

| 상수 | 값 | 쓰는 곳 |
|---|---|---|
| 지연 울림 창 | 10분(`late ≤ 10분`) | recovery, reconcile |
| 회차 만료 | `plannedAt + 60분`(이 순간부터 닫힘) | 전부 |
| 울림 한 주기 최대 | 10분, `min(시작 + 10분, 만료)` | reconcile |
| 스누즈 길이 단계 | 1, 2, 3, 4, 5, 10, 15, 20, 25, 30분 | memberReducer, snoozeGate |
| 알람 스누즈 설정값 | 5, 10, 15분(기본 5) | consent(`snoozeMinutes`) |
| 총 스누즈 상한 | 3회(본인 + 원격) | memberReducer, snoozeGate, consent |
| 원격 스누즈 상한 | 2회 | snoozeGate, consent |
| 같은 행위자 원격 스누즈 간격 | 60초(`now − 마지막 < 60초`면 막음) | snoozeGate, consent |
| 울림 증거 유효 | 30초 | consent |
| GROUP 전파 창 | 서버 수신 − 행동 시각 ≤ 120초 | consent |
| 제어 명령 TTL 상한 | 120초 | consent, protocol |
| 오프라인 행동 기록 창 / 시계 앞섬 허용 | 30일 / 5분 | snoozeGate |
| 미리 예약 수 | 다음 2회차 | reconcile |
| 장기 미접속 | 30일 이상 | succession |
| 계획 질의 한도 | `plan` 창 0~366일(`until − from`, 366 × 24시간), `next` 개수 0~100 | plan |
| eventId 기억 | 처음 본 순서로 가장 최근 64개 | memberReducer |
| 알람 제목 | 1~80 code point | revision(`edits`) |
| 계획 알고리즘 버전 | 1 | protocol, occurrenceId |
| 회차 ID namespace | `c55fd2f2-1569-5362-b84e-8ace7f38f41b` = uuid5(NAMESPACE_URL, `urn:letsalarm:occurrence:v1`) | occurrenceId |
| effect ID namespace | `a61a50bd-9854-51e1-857a-376681c7f649` = uuid5(NAMESPACE_URL, `urn:letsalarm:effect:v1`) | occurrenceId, consent |
| FCM 수신자 한도 / 짧은 명령 목표 | 3,500B / 1,500B | protocol |

## 3. 시간·회차

### 3.1 wallTimeToUtc

`cases[]`: `local`(벽시계 일시), `zone` → `utc`(instant). 2.4 규칙 그대로. 30·45분 오프셋, LA·London 틈과 겹침을 담는다.

### 3.2 plan (PRD 6.3, FR-017)

케이스: `alarmId`, `versions[]`, `deletedAt`(instant|null), `query`, `display`(시간대 배열, 선택), `expected[]`.

- 버전: `version`(64비트, 양수), `effectiveAt`, `localTime`, `weekdays`(이름 배열, `[]`=일회성), `zoneId`, `startDate`, `endDate`(null=끝 없음, 그날 포함), `enabled`.
  버전은 `version` 순이고 `effectiveAt`도 그 순서로 커져야 한다.
- **버전 창**: 버전 k는 `effectiveAt_k < plannedAt ≤ min(effectiveAt_(k+1), deletedAt)`인 회차를 갖는다(아래 끝은 열림, 위 끝은 닫힘. 마지막 버전의 위 끝은 `deletedAt` 또는 없음).
  첫 버전의 수락 순간과 같은 회차는 생기지 않는다(`created-exactly-at-occurrence`). 후속 버전의 수락 순간과 같은 회차는 이전 버전의 것이다(이전 버전의 위 끝이 닫혀 있다, `edit-exactly-at-occurrence`). `deletedAt`과 같은 회차도 남는다(`deleted-exactly-at-occurrence`). `deletedAt`이 epoch(`1970-01-01T00:00:00Z`, instant 0)여도 경계다(`deleted-at-epoch-zero`).
  알람 단위 `lastTriggeredDate`는 없다. 당일 수정으로 더 늦은 시각이 되면 그날 새 회차가 생긴다.
- **날짜**: `enabled=false`면 없음. 일회성은 `startDate` 하루, 반복은 `startDate ≤ d ≤ endDate`이고 알람 시간대의 날짜 `d`의 요일이 `weekdays`에 있는 날. `plannedAt = 벽시계(d, localTime, zoneId)`(2.4).
- **같은 순간**: 한 버전에서 두 날짜가 같은 instant가 되면 회차 하나만 두고 `localDate`는 늦은 날짜다(Apia).
- **질의**: `{"kind": "plan", "from", "until"}` → `from ≤ plannedAt < until`. `{"kind": "next", "after", "count"}` → `plannedAt > after`인 처음 `count`개. 둘 다 `plannedAt` 오름차순이고 버전 경계를 넘는다.
- **질의 한도**(2026-12-21 결정, 옛 구현 값): `plan`은 `from ≤ until`이고 `until − from ≤ 366일`이어야 한다. 366일은 달력이 아니라 경과 시간(366 × 24시간)이다. `next`의 `count`는 0~100이다.
  벗어난 질의는 오류로 거부해야 하고, 한도까지 잘라 돌려주면 안 된다. 경계값 0일·366일, 0개·100개는 받는다(`window-exactly-366-days`, `window-empty`, `next-count-zero`, `next-count-100`).
- **`invalid[]`**: 케이스와 같은 입력(`name`, `note`, `alarmId`, `versions`, `deletedAt`, `query`, `expected` 없음)으로, 질의를 거부해야 한다(366일 + 1ms·1ns, 1ms·1ns 뒤집힌 창, 101개, 음수). 창은 전체 정밀도(2.3)로 재므로 1ns 넘침도 거부한다.
- **규칙 검사**: 일회성 버전(`weekdays` `[]`)은 `endDate`가 없어야 하고(`startDate`와 같은 날이어도 거부), `endDate`가 있으면 `startDate` 이후(같은 날 포함)여야 한다(5.7 유효한 규칙과 같다). 벗어난 버전이 하나라도 있으면 그 버전 목록으로 계획을 만드는 것(타임라인 생성)을 거부해야 한다.
- **`invalidRules[]`**: `name`, `note`, `alarmId`, `versions`, `deletedAt`(질의·`expected` 없음). 규칙 검사에 걸리는 버전 목록이라 계획을 만들 수 없어야 한다(일회성 + 끝 날짜, 같은 날 끝 날짜, 두 번째 버전만 일회성 + 끝 날짜, 끝 날짜 < 시작 날짜).
- **기대값**: `expected[]`는 순서까지 같아야 한다. 항목은 `id`(3.3), `scheduleVersion`, `plannedAt`, `localDate`(알람 시간대 날짜), `display`(질의에 `display`가 있을 때 시간대 → 그 시간대 벽시계 `YYYY-MM-DDTHH:MM`).
- **검증**: 러너는 나온 회차마다 `(scheduleVersion, plannedAt)`로 다시 확인해 같은 회차를 얻고, `scheduleVersion + 1`로는 아무것도 얻지 못해야 한다(서버가 위조·낡은 회차를 거르는 연산).

### 3.3 occurrenceId (PRD 6.3.1, 7.1)

- **회차 ID** = UUIDv5(회차 namespace, UTF-8(`name`)), `name = "<alarmId>|<scheduleVersion>|<plannedAt>"`.
  `alarmId`는 소문자로 정규화한 하이픈 36자, `scheduleVersion`은 양의 10진수(앞자리 0 없음), `plannedAt`은 UTC 초 단위 `YYYY-MM-DDTHH:MM:SSZ`(항상 초까지, 연도 0001~9999).
- **effect ID** = UUIDv5(effect namespace, UTF-8(`"<originActionId>|<targetUserId>|<type>"`)), 두 UUID는 소문자 정규화, `type`은 `DISMISS`/`SNOOZE`.
- UUIDv5는 RFC 9562 5.5(RFC 4122 4.3): SHA-1(namespace 16바이트 ‖ name)의 앞 16바이트, 6번 바이트 상위 4비트 `0101`, 8번 바이트 상위 2비트 `10`.

| 섹션 | 판정 |
|---|---|
| `namespace`, `effectNamespace` | `{base, name, uuid}`: uuid5(base, name) = uuid이고 구현의 상수와 같다 |
| `rfcExamples[]` | `{namespace, name, uuid}` 일반 UUIDv5 벡터 |
| `cases[]` | `{alarmId, scheduleVersion, plannedAt}` → `name`, `nameHex`(name의 UTF-8 바이트 hex), `id`. 대문자 alarmId, 오프셋 입력, 여러 자리 버전, 2^53+1 버전 |
| `invalid[]` | 거부해야 한다: UUID 아님, 중괄호, 하이픈 없는 UUID, 버전 0, 소수 초 plannedAt |
| `effects[]` | `{originActionId, targetUserId, type}` → `id`(대문자 입력 정규화 포함) |

### 3.4 sha1

`cases[]`: 입력은 `utf8`(문자열의 UTF-8 바이트) 또는 `repeat`×`times`, 기대값 `sha1`(소문자 hex 40자). FIPS 180 벡터와 패딩 경계(55·56·63·64·65바이트), 멀티바이트.
UUIDv5의 바탕이라 자체 SHA-1을 구현한 구현만 적용한다. 플랫폼 SHA-1을 쓰면 해당 없음으로 둘 수 있다(`occurrenceId`가 결과를 고정한다).

## 4. 울림·복구 (단말)

### 4.1 recovery (PRD 3.1, 6.3.9)

`plannedAt`(매개변수), `cases[]`: `now`, `handled` → `action`. `late = now − plannedAt`일 때:

1. `handled` → `ALREADY_HANDLED`(다른 조건보다 먼저)
2. `now < plannedAt` → `SCHEDULE`
3. `0 ≤ late ≤ 10분` → `LATE_RING`(`now = plannedAt`도 여기)
4. `10분 < late < 60분` → `MISSED`
5. `late ≥ 60분` → `EXPIRED`

러너는 케이스의 `action` 집합이 다섯 값 전부인지도 확인한다(`covers-all-actions`).

### 4.2 memberReducer (PRD 6.4, 7.1)

한 기기에서 (회차, 사용자) 하나의 상태 기계와 그 파생값의 서버 투영. 매개변수 `occurrenceId`, `self`(사용자), `plannedAt`(만료 = +60분). 섹션 `scenarios[]`(기기의 이벤트 재생: `membershipEpoch`(64비트|null, 생략=null), `steps[]`), `revokedRedelivery[]`(형식은 `scenarios`와 같다: 적용된 뒤 철회된 effect가 다시 올 때, 아래 이벤트 표의 `effect`)와 `serverView[]`(아래 끝).

**상태**: 확정 본인 상태(OwnState: `kind` NONE/SNOOZED/DISMISSED, `snoozeUntil`, `ownSnoozeCount`, `remoteSnoozeCount`, `revision`, `actionAt`, `lastActionId`), 행동 일지(actionId, 종류, 시각, 스누즈 끝, 상태 PENDING/ACCEPTED/REJECTED), effect 기록(적용 여부, 거부 이유, 철회 여부), 표식(울림 시작·누락·이 기기만 해제), 본 eventId 목록.
모든 반영에 기기 안의 증가 순번을 붙이고 "가장 최근"은 이 순번으로 정한다(기기 간 시계를 쓰지 않는다).

**파생값** (시각 `now`):

- `dismissSource`: 확정 `kind=DISMISSED`이거나 일지에 DISMISS가 있으면(일지 상태와 무관) `SELF`, 아니면 적용된 DISMISS effect가 있으면 `GROUP_APPLIED`, 아니면 null.
- `status`: `dismissSource`가 있거나 이 기기만 해제했으면 `DISMISSED`. 아니면 가장 최근 단계(울림 표식, 누락 표식, 스누즈 중 최신 순번)가 누락이면 `MISSED`, `now ≥ 만료`면 `EXPIRED`, 울림이면 `RINGING`, 스누즈면 `SNOOZED`, 없으면 `SCHEDULED`.
  스누즈는 확정 상태의 SNOOZED(`snoozeUntil` 있음, 순번은 그 상태가 확인한 일지 항목 또는 도착 순번), 일지의 SNOOZE, 적용된 SNOOZE effect다.
  확정 SNOOZED와 그것이 확인한 일지 SNOOZE는 순번이 같다. 이 동점에서는 확정 SNOOZED가 최신 스누즈다: 끝은 확정 `snoozeUntil`, 안 시각은 확정 상태의 도착 시각(`confirmed-snooze-wins-its-own-action`, `confirmed-snooze-known-when-it-arrived`).
- `nextRingAt`: SCHEDULED면 `plannedAt`. SNOOZED면 최신 스누즈의 끝인데, 그 스누즈를 안 시각 < 끝 < 만료일 때만(지난 스누즈로 새 울림 금지). 그 밖은 null.
  안 시각은 일지 항목은 행동 시각, effect는 도착 시각, 확정 상태는 도착 시각(없으면 `actionAt`, 그것도 없으면 `plannedAt`).
- `remoteSnoozeCount` = max(확정의 값, 모든 effect 기록의 값). `totalSnoozeCount` = max(본인 + 원격, 모든 effect 기록의 `snoozeCount`), 본인 = max(확정 `ownSnoozeCount` + 대기 중 일지 SNOOZE 수, 일지 SNOOZE 수).
- `canSnooze(now, m)` = RINGING ∧ m이 스누즈 단계 ∧ total < 3 ∧ `now + m분 < 만료`.

**이벤트** (`event`, 모두 `at` instant):

| event | 필드 | 규칙(위에서부터 처음 걸린 것) |
|---|---|---|
| `ringStarted` | `cycleId` | 같은 cycleId 있음 → DUPLICATE. 상태 RINGING → REJECTED `ALREADY_RINGING`, SCHEDULED·SNOOZED 밖 → REJECTED `<상태 이름>`. 그 밖 APPLIED(울림 표식) |
| `ringTimedOut` | `cycleId` | 최신 단계가 그 cycle의 울림이고 RINGING일 때만 APPLIED(누락 표식, 해제 아님), 아니면 STALE |
| `recoveryMissed` | | MISSED → DUPLICATE, SCHEDULED·SNOOZED 밖 → REJECTED `<상태 이름>`, 그 밖 APPLIED(누락 표식) |
| `dismissedHere` | | 이미 → DUPLICATE, RINGING·SNOOZED 밖 → REJECTED `<상태 이름>`, 그 밖 APPLIED. 이 기기에서만 끝나고 어디에도 보내지 않으며 `dismissSource`는 그대로다 |
| `localAction` | `actionId`, `type`, `scope`(기본 `SELF_DEVICES`), `snoozeMinutes`(SNOOZE) | 같은 actionId → DUPLICATE. 끝난 상태(DISMISSED·MISSED·EXPIRED) → `TERMINAL`. SNOOZE: 분 없음 → `INVALID_SNOOZE`, RINGING 아님 → `NOT_RINGING`, 단계 밖 → `INVALID_SNOOZE`, total ≥ 3 → `SNOOZE_LIMIT`, `at + 분 ≥ 만료` → `PAST_EXPIRY`. 그 밖 APPLIED(일지 PENDING, 스누즈 끝 = `at + 분`) |
| `actionResult` | `actionId`, `accepted`, `state`(OwnState, 선택) | 모르는 actionId → REJECTED `UNKNOWN_ACTION`. 대기 중이면 ACCEPTED/REJECTED로 표시. `state`가 있으면 아래 확정 반영. 결과는 대기 중이던 항목이면 APPLIED, 아니면 확정 반영 결과(없으면 DUPLICATE) |
| `serverState` | `eventId`, `membershipEpoch`(키 없음=시나리오 값), `state` | 본 eventId → DUPLICATE. 시나리오 epoch와 정확히 같지 않으면(null끼리는 같음) REJECTED `MEMBERSHIP_EPOCH`. 그 밖 확정 반영 |
| `effect` | `eventId`, `effect`, `consent` | 본 eventId → DUPLICATE. 같은 effectId 기록이 있고 철회되지 않았으면 DUPLICATE. 철회된 기록이면 REJECTED `REVOKED`: 그 effect의 `snoozeCount`·`remoteSnoozeCount`는 기록에 남기고(각각 큰 값), 이미 적용된 기록은 적용된 채로 둔다(`revoked-snooze-still-counts`, `revokedRedelivery`). 아니면 수신 검사. 통과 APPLIED(적용), 실패 REJECTED `<이유>`(기록은 남긴다) |
| `effectRevoked` | `eventId`, `effectId` | 본 eventId 또는 이미 철회 → DUPLICATE, 그 밖 APPLIED. 이미 적용된 effect는 되돌리지 않는다(자동 재울림 없음), 아직 없던 effect는 앞으로 오면 거부된다 |

**확정 반영**: revision guard(5.1, 지금 값이 0이면 없음으로 본다)가 APPLIED가 아니면 그 결과(DUPLICATE/STALE). 확정이 DISMISSED인데 새 값이 DISMISSED가 아니면 REJECTED `TERMINAL`.
그 밖에는 값을 받고, `lastActionId`와 같은 일지 항목이 있으면 그 항목까지(순번 이하)의 대기 중 항목을 ACCEPTED로 바꾼다. 확정 값의 인과 위치는 그 일지 항목이고, 없으면 도착 순간이다. 그 뒤의 로컬 행동은 더 새롭다.

**eventId 기록**: `serverState`·`effect`·`effectRevoked`는 eventId를 가장 먼저 본다. 이미 본 eventId면 다른 검사 없이 DUPLICATE이고, 처음 보는 eventId는 결과(APPLIED·DUPLICATE·STALE·REJECTED)와 상관없이 본 것으로 기록한 뒤 나머지 규칙(epoch, revision guard, 끝난 상태, 수신 검사)을 적용한다(`epoch-rejected-event-stays-seen`: epoch로 거부된 eventId가 맞는 epoch로 다시 와도 DUPLICATE).
그래서 확정이 DISMISSED인데 revision이 더 높은 SNOOZED가 오면 처음은 REJECTED `TERMINAL`, 같은 이벤트가 다시 오면 DUPLICATE이고, 확정 상태는 그대로다(`server-state-terminal-records-event`).
기억은 (회차, 사용자)마다 처음 본 eventId 가장 최근 **64개**다(2026-12-21 결정, 옛 구현 값). 65번째 새 eventId가 오면 가장 먼저 본 것을 잊는다. 이미 기억하는 eventId가 다시 와서 DUPLICATE가 되어도 순서는 바뀌지 않는다.
잊은 eventId가 다시 오면 처음 보는 것으로 다루고 나머지 규칙이 판정한다(`event-memory-keeps-64`: revision guard가 STALE로 버린다).

**거부의 흔적**: 위 eventId 기록에 더해 `effect` 거부는 기록(적용 안 됨, 이유, 그 effect의 `snoozeCount`·`remoteSnoozeCount`)도 남기므로, 거부된 원격 스누즈도 `remoteSnoozeCount`·`totalSnoozeCount`를 올린다(`remote-snooze-only-while-ringing-same-cycle`). 철회 때문에 거부된 effect(`REVOKED`)도 같다. 그 밖의 REJECTED는 상태를 바꾸지 않는다.

**수신 검사**(GROUP_REMOTE effect, 순서대로 처음 걸린 이유): `WRONG_TARGET`(회차·대상 사용자 다름), `MEMBERSHIP_EPOCH`(상태 epoch·동의 epoch가 effect epoch와 정확히 같지 않음), `TTL_EXPIRED`(`at ≥ effect.expiresAt`), `OCCURRENCE_CLOSED`(`at ≥ 만료`), `PENDING_REVOKE`, `CONSENT_OFF`, `CONSENT_EPOCH`(동의 epoch ≠ `targetConsentEpoch`), `TERMINAL`, SNOOZE만: `NOT_RINGING`, `CYCLE_MISMATCH`(현재 울림 cycle ≠ `ringingCycleId`), `INVALID_SNOOZE`(`snoozeUntil` 없음, `≤ at`, `≥ 만료`).

**입력 기본값**: OwnState 생략 필드는 NONE·null·0·`"0"`. `effect`: `effectId`, `type`, `targetConsentEpoch`, `expiresAt` 필수, `originActionId` 아무 값, `occurrenceId`·`targetUserId` 기본은 매개변수, `membershipEpoch` 키 없음=시나리오 값, `snoozeUntil`·`snoozeCount`·`remoteSnoozeCount`·`ringingCycleId` 선택.
`consent`(수신 기기의 그 종류 동의): `allow` 기본 true, `epoch` 기본 `targetConsentEpoch`, `pendingRevoke` 기본 false, `membershipEpoch` 키 없음=시나리오 값.

**check 키**: `at`(필수, 판정 시각), `status`, `nextRingAt`(null 가능), `totalSnoozeCount`, `canSnooze`(정수 m이면 `canSnooze(at, m)`이 참, `null`이면 `canSnooze(at, 5)`가 거짓), `dismissSource`, `ownKind`(확정 `kind`), `dismissedHere`, `journal`({actionId: 일지 상태}), `effects`({effectId: 적용 여부}).

**serverView[]** (서버 투영: 그룹 현황과 개인 기록의 한 사람 행, PRD 5.3·FR-012·FR-013): `own`(OwnState, 생략=NONE, SNOOZED면 `snoozeUntil` 필수), `applied[]`(적용된 그룹 effect를 적용 순서대로: `type`, `appliedAt`, SNOOZE면 `snoozeUntil`), `views[]`(`now`, `status`, `dismissSource`).
서버에는 울림·누락 표식과 행동 일지가 없으므로 위 파생값을 확정 본인 상태와 적용된 effect만으로 계산한다. 거부·취소된 effect는 입력에 넣지 않는다(서버가 적용 결과로 거른다).

- `dismissSource`: own `kind=DISMISSED` → `SELF`, 아니면 적용된 DISMISS가 있으면 `GROUP_APPLIED`, 아니면 null.
- `status`: `dismissSource`가 있으면 `DISMISSED`(만료 뒤에도), 아니면 `now ≥ 만료`면 `EXPIRED`, own SNOOZED이거나 적용된 SNOOZE가 있으면 `SNOOZED`(스누즈 끝이 지나도 만료 전까지), 아니면 `SCHEDULED`. 서버 투영은 `RINGING`·`MISSED`를 내지 않는다.
- 이 섹션이 판정하지 않는 것: 그룹 현황에서 보이는 행 선택과 `publicUpdatedAt`은 5.3 `groupView`, 행의 `respondedAt`(own `actionAt`과 적용 시각 중 가장 늦은 것)은 server-go-plan 3.2 블랙박스 비교 시험이다.

### 4.3 reconcile (PRD 6.3.6·6.3.7·6.3.9, FR-014)

한 알람의 계획과 로컬 원장을 맞춰 회차마다 할 일을 정한다. 앱 시작·푸시·부팅·시각 변경마다 돌 수 있게 멱등이다.
매개변수 `alarm`, `zoneId`(`Africa/Abidjan`, UTC+0), `startDate`, `self`. `scenarios[]`:

- `versions[]` 또는 `null`: 3.2의 버전이되 `zoneId`·`startDate`는 매개변수, `weekdays` 생략=매일, `enabled` 생략=true. `deletedAt`, `ringableFrom`(선택). `null`이면 규칙을 모른다.
- `pinned: true`: 규칙 없이 원장만 믿는 Direct Boot 사본(`versions`는 null). 새로 만들지 않고 계획 밖이라고 취소하지 않으며, 나머지 판단은 같다.
- `ledger[]`: `version`, `plannedAt`, `cancelled`(기본 false, 취소 tombstone), `finalized`(기본 false), `events[]`(4.2 이벤트를 `self`·epoch null로 재생한 회차 상태, 없으면 상태 없음). 회차 ID는 3.3으로 계산한다.
- `runs[]`: `now`, `monotonicSnooze`(선택, {키: {`snoozeUntil`, `dueAt`}}), `expected`({키: 결정}).

**후보**: 원장의 회차 전부 + (규칙이 있으면) `now − 60분 ≤ plannedAt ≤ now`인 계획 회차 중 울릴 몫인 것 + `now` 뒤 계획 회차 2개.
울릴 몫 = 원장에 있음 ∨ `ringableFrom` 없음 ∨ `plannedAt > ringableFrom` ∨ `plannedAt > now`(S1-d9: 서버에 오기 전 회차는 그것을 기록한 기기만 울린다).

**상태**: 원장 회차 상태가 있으면 그 `status(now)`(4.2), 없으면 `now ≥ 만료`면 EXPIRED, 아니면 SCHEDULED. "응답한 순간" = 취소되지 않았고 상태가 SCHEDULED가 아닌 원장 항목의 (`plannedAt`, ID).

**결정** (후보마다, 위에서부터):

1. `cancelled` 또는 `finalized` → `NONE`
2. SCHEDULED:
   - 취소 이유가 있으면 `CANCEL`. pinned가 아니면: 규칙 없음 → `OUT_OF_PLAN`; 규칙이 이 회차를 만들면(3.2 검증) 이유 없음; `deletedAt`이 있고 `plannedAt > deletedAt` → `DELETED`; 더 높은 버전 중 `effectiveAt < plannedAt`인 것이 있으면 → `SUPERSEDED`; 그 밖 → `OUT_OF_PLAN`.
   - 다른 ID가 같은 순간에 응답했으면 `CANCEL` `DUPLICATE_INSTANT`.
   - 그 밖은 recovery(4.1): SCHEDULE → `REGISTER`(at=`plannedAt`), LATE_RING → `LATE_RING`(at=`now`, until=`min(now + 10분, 만료)`), MISSED → `MARK_MISSED`, EXPIRED → `FINALIZE`.
3. 끝난 상태: 원장에 없는 EXPIRED 회차 → `NONE`, 그 밖 → `FINALIZE`.
4. RINGING: 마감 = `min(울림 시작 + 10분, 만료)`. `now < 마감` → `RESUME_RING`(at=`now`, until=마감), 아니면 `TIME_OUT`.
5. SNOOZED: 저장된 끝 = `nextRingAt(now)`, 없으면 `NONE`(늦게 안 스누즈는 새 울림을 만들지 않는다). `monotonicSnooze[키].snoozeUntil`이 저장된 끝과 같으면 끝 = 그 `dueAt`(같은 부팅의 monotonic 카운트다운), 아니면 저장된 끝.
   `now < 끝` → `REGISTER_SNOOZE`(at=끝). 아니면 `now − 끝 ≤ 10분` → `LATE_RING`(2와 같은 at·until), 그 밖 `MARK_MISSED`.

**기대값**: 키는 `v<version>@<plannedAt>`(2.3 표기), 값은 `{action, at, until, reason}`(해당 없는 것은 생략 또는 null). 후보 전부(NONE 포함)를 키로 하는 맵 전체가 같아야 한다. 순서는 판정하지 않는다.

## 5. 동기화·서버 행동 (PRD 6.4)

### 5.1 revision

| 섹션 | 판정 |
|---|---|
| `guard[]` | `{current(null 가능), incoming, expect}`: current가 null이거나 incoming > current → `APPLIED`, 같으면 `DUPLICATE`, 작으면 `STALE`. alarm·participation·memberState revision은 따로 비교한다 |
| `epochs[]` | `{current, incoming, expect}`(둘 다 null 가능): 같으면(null끼리 포함) `MATCH`, 한쪽만 null이거나 incoming < current → `STALE`, 크면 `AHEAD`. epoch는 정확히 같아야만 받는다 |
| `alarmSequences[]` | 기기 쪽 알람 사본에 `upsert`·`delete`를 차례로 적용(아래) |
| `prune` | `versions[]`(`scheduleVersion`, `effectiveAt`)와 `cases[]`(`retainAfter` → `expect` 남는 버전 목록): 버전 창의 위 끝(다음 버전의 `effectiveAt`과 `deletedAt` 중 이른 것)이 `retainAfter`보다 뒤이거나, 위 끝이 없거나, 마지막 버전이면 남긴다 |
| `edits` | 조건부 편집(baseRevision CAS, 아래) |
| `receipts[]` | 멱등 키 영수증: `existing` null → `NEW`, 같은 `requestHash` → `REPLAY <result>`, 다르면 `CONFLICT` |

**alarmSequences**: 사본은 처음엔 없다(revision 0).
- `upsert`(`eventId`, `revision`, `scheduleVersion`, `effectiveAt`, `localTime`): 본 eventId → DUPLICATE. tombstone이면 REJECTED `GONE`(어떤 revision이든 되살리지 않는다). guard가 APPLIED가 아니면 그 결과.
  같은 버전을 바꿔 넣고 버전 순으로 정렬했을 때 `effectiveAt`이 커지지 않으면 REJECTED `SCHEDULE_ORDER`. 그 밖 APPLIED.
  정의는 GROUP 알람, 제목 `"rev<revision>"`, 규칙은 `localTime` 매일 `Asia/Seoul` 2026-10-01부터.
- `delete`(`eventId`, `revision`, `deletedAt`): 본 eventId → DUPLICATE. 이미 tombstone → DUPLICATE(어떤 revision이든). `revision ≤ 사본 revision` → STALE. 그 밖 APPLIED(tombstone, revision을 high-watermark로 보존). upsert보다 먼저 와도 된다.
- check: `revision`, `versions`(알고 있는 버전 오름차순), `tombstoned`, `title`, `deletedAt`.

**edits**: `start`(`revision`, `scheduleVersion`, `effectiveAt`, `localTime`, `title`)인 개인 알람(규칙 매일 `Asia/Seoul` 2026-10-01부터)에 `steps[]`를 적용한다.
- `edit`(`baseRevision`, `title`, `localTime`, `acceptedAt`): 삭제됐으면 `GONE`, `baseRevision ≠ revision` → `CONFLICT`(`currentRevision`). 그 밖 `ACCEPTED`, revision + 1.
  규칙이 바뀌면 새 버전(`scheduleVersion + 1`, `effectiveAt = max(acceptedAt, 이전 effectiveAt + 1ms)`: 로컬 시계가 뒤로 가도 단조 증가, `newScheduleVersion` true), 제목만 바뀌면 버전과 회차 ID 유지.
- `delete`(`baseRevision`, `acceptedAt`): `GONE`/`CONFLICT` 검사 뒤 `ACCEPTED`, revision + 1, `deletedAt = acceptedAt`.
- **제목 한도**(2026-12-21 결정, 옛 구현 값): 알람 제목은 1~80 code point(유니코드 스칼라 값의 수)여야 한다. 서로게이트 쌍으로 쓰는 BMP 밖 문자(이모지)도 하나이고, 결합 문자는 앞 글자와 따로 하나씩 센다(보이는 글자 수가 아니다). 앞뒤 공백을 잘라 내지 않는다.
  알람을 만들거나 편집할 때 벗어나면 오류로 거부한다. fixture의 `edit`는 `expect: "ERROR"`이고 상태는 그대로다(80자·81자, 빈 제목, 이모지 80개·81개, 결합 문자로 81 code point). 그 밖의 검사(`GONE`, `CONFLICT`)와의 순서는 정하지 않는다(fixture는 섞지 않는다).

### 5.2 snoozeGate (PRD 3.1, 7.1)

서버의 MemberActionGate와 본인 행동 수락. 매개변수 `actor`, `plannedAt`(만료 = +60분). 게이트 = `{actionRevision, snoozeCount(본인+원격), remoteSnoozeCount, lastRemoteByActor{행위자: instant}}`, 횟수는 수락 때 쓰고 돌려주지 않는다.

- **원격 막음** `remoteSkip(gate, actor, now)`: `remoteSnoozeCount ≥ 2` → `REMOTE_LIMIT`, `snoozeCount ≥ 3` → `TOTAL_LIMIT`, 같은 행위자의 마지막 원격 스누즈와 `now − 마지막 < 60초` → `COOLDOWN`, 그 밖 null.
  `matrix[]`: `{ownSnoozeCount, remoteSnoozeCount}`로 게이트(total = 둘의 합)를 만들어 `remoteSkip`과 `ownAllowed`(= total < 3)를 본다. 다른 사람이 본인의 마지막 한 번을 먼저 쓸 수 없다. `cooldown[]`: `{now, lastRemoteByActor, expect}`.
- **본인 행동 수락** `ownActions[]`: `own`(OwnState), `gate`, `now`, `request`(`actionId`, `type`, `baseMemberRevision`, `clientActionAt`, `snoozeUntil`), `expected`. 위에서부터:
  1. `clientActionAt > now + 5분` 또는 `now − clientActionAt > 30일` → REJECTED `CLIENT_TIME_RANGE`
  2. `clientActionAt ≥ 만료` → REJECTED `OCCURRENCE_CLOSED`
  3. DISMISS: 이미 DISMISSED → `ALREADY_DISMISSED`(그대로). 아니면 ACCEPTED: `kind=DISMISSED`, `snoozeUntil=null`, revision + 1, `actionAt=clientActionAt`, `lastActionId`, 게이트 `actionRevision + 1`. 해제는 낡은 base여도 받는다.
  4. SNOOZE: `snoozeUntil` 없음 → REJECTED `INVALID_SNOOZE`; DISMISSED → CONFLICT `TERMINAL`; `baseMemberRevision ≠ own.revision` → CONFLICT `REVISION`; `clientActionAt < plannedAt` → REJECTED `NOT_STARTED`;
     `snoozeUntil − clientActionAt`이 스누즈 단계가 아니거나 `snoozeUntil ≥ 만료` → REJECTED `INVALID_SNOOZE`; 게이트 total ≥ 3 → REJECTED `SNOOZE_LIMIT`.
     그 밖 ACCEPTED: 게이트 `actionRevision + 1`, `snoozeCount + 1`; own `kind=SNOOZED`, `snoozeUntil`, `ownSnoozeCount + 1`, `remoteSnoozeCount = 게이트 값`, revision + 1, `actionAt`, `lastActionId`.
  - `expected`: `result`(`ACCEPTED`/`ALREADY_DISMISSED`/`CONFLICT`/`REJECTED`), `code`, `own`(적힌 필드만, null은 null), `gate`(`actionRevision`, `snoozeCount`, `remoteSnoozeCount`). CONFLICT의 own은 지금 서버 값이다.

### 5.3 consent (PRD 3.1, 6.4, 7.1)

매개변수 `alarm`, `actionId`, `plannedAt`. **Participation 기본값**: `alarmId`=`alarm`, `optedIn` true, `revision` `"1"`, `membershipEpoch` `"7"`(키 없음일 때, `null`은 값 없음), `snoozeMinutes` 5, 두 scope `SELF_DEVICES`, 두 allow false, 두 consentEpoch `"0"`.
`allows(type)`·`consentEpoch(type)`·`scope(type)`은 DISMISS면 dismiss 쪽, SNOOZE면 snooze 쪽 필드다. GROUP scope는 그 종류의 본인 동의가 있어야만 성립한다.

**policy[]** (`start` + `ops[]` → `expected`):
- `setAllow`(`type`, `allow`): 값이 같으면 그대로(revision도 그대로). 바뀌면 allow, 그 종류 consentEpoch + 1, 끄면 그 scope를 `SELF_DEVICES`로, revision + 1.
- `revoke`(`types`): 종류마다 `setAllow(false)`.
- `setScope`(`type`, `scope`, `alarmScope`, `expect`): GROUP scope를 개인 알람에 → `PERSONAL_SELF_ONLY`, 동의 없이 → `CONSENT_REQUIRED`(그대로). 같은 scope → `OK` 그대로, 바뀌면 `OK`, revision + 1.
- `expected`: 적힌 필드(allow·epoch·scope·revision)만 비교한다.

**localConsent[]** (`confirmed` + `steps[]`): 기기의 내 participation 사본. `confirmed`(받은 서버 값 중 최신)와 `pendingRevoke`(이 기기가 철회했지만 서버가 아직 받지 않은 종류)를 따로 둔다.
- `allows(t)` = confirmed가 허용 ∧ t ∉ pendingRevoke. `receiver(t)` = (confirmed allow, confirmed epoch, t ∈ pendingRevoke).
- **더 새로움** = 서버 revision > confirmed revision ∧ 두 consentEpoch가 줄지 않음.
- **같은 participation**: 서버 값과 응답(`applyServer`의 `server`, `revokeSettled`의 `answer`, 5.5 `local`의 `base` 응답·`accept`·`reject`)은 `alarmId`·`userId`가 confirmed와 정확히 같아야 한다. 다르면 오류(`expect: "ERROR"`)이고 사본은 바뀌지 않는다(`answers-for-another-row-are-errors`).
- `revokeLocally`(`types`): pendingRevoke에 더한다(즉시 막음).
- `applyServer`(`server`, `expect`): guard가 APPLIED가 아니면 그 결과, 더 새롭지 않으면 `STALE`, 그 밖 confirmed를 바꾸고 `APPLIED`. **서버 값은 pendingRevoke를 풀지 않는다**(다른 기기의 철회 뒤 재동의일 수 있다).
- `revokeSettled`(`types`, `answer`, `expect` 선택: `"ERROR"`만): 그 종류를 pendingRevoke에서 빼고, answer가 더 새로우면 confirmed로 받는다. `revokeDropped`(`types`): 빼기만 한다(서버의 최종 거절).
- check: `allows`({종류: 불리언}), `pending`(종류 집합), `receiver`(`{type, allow, epoch, pendingRevoke}`), `revision`(confirmed).

**fanOut[]** (서버의 GROUP 대상 선정): `alarmScope`, `actor`(`userId`, `participation`, `membershipActive` 기본 true, `shareResponse` 기본 false), `request`(`type`, `requestedScope`, `clientActionAt`, actionId는 매개변수), `serverReceivedAt`, `candidates[]`, `expected`.
회차는 (`alarm`, 버전 1, `plannedAt`). 후보: `participation`(필수), `membershipActive` 기본 true, `currentMembershipEpoch` 키 없음=`"7"`, `own`(OwnState), `gate`(5.2), `ringing`(`reportedAt`, `ringing`, `cycleId`, 선택).

1. 전파 없음(`noFanOut`, 순서대로): `requestedScope=SELF_DEVICES` → `SELF_SCOPE`; 개인 알람 → `PERSONAL_ALARM`; 행위자 비활성·미참여 → `ACTOR_NOT_PARTICIPATING`; 행위자가 그 종류 미동의 → `ACTOR_CONSENT_OFF`; 행위자 scope가 GROUP 아님 → `ACTOR_SCOPE_SELF`;
   `serverReceivedAt − clientActionAt > 120초` → `TOO_LATE`; `serverReceivedAt < plannedAt` → `NOT_STARTED`; `serverReceivedAt ≥ 만료` → `OCCURRENCE_CLOSED`.
2. 후보를 `userId` 오름차순으로 보며 행위자 자신은 건너뛴다(표시도 안 함). 건너뜀(`skipped`): 비활성·미참여·`currentMembershipEpoch`와 participation epoch가 MATCH 아님 → `NOT_PARTICIPATING`; 그 종류 미동의 → `CONSENT_OFF`; own DISMISSED → `TERMINAL`.
3. TTL = `min(serverReceivedAt + 120초, 만료)`. DISMISS: effect(`targetConsentEpoch` = 대상의 그 종류 epoch, `membershipEpoch` = 대상 participation epoch, `expiresAt` = TTL).
4. SNOOZE: 울림 증거가 없거나 `ringing` false거나 `serverReceivedAt − reportedAt > 30초` → own SNOOZED면 `ALREADY_SNOOZED`, 아니면 `NOT_RINGING`. 다음 `remoteSkip`(5.2) → `REMOTE_LIMIT`/`TOTAL_LIMIT`/`COOLDOWN`. `serverReceivedAt + 대상 snoozeMinutes ≥ 만료` → `PAST_EXPIRY`.
   통과하면 게이트를 쓴다(`actionRevision`·`snoozeCount`·`remoteSnoozeCount` + 1, `lastRemoteByActor[actor] = serverReceivedAt`) → `gates[대상]`. effect: `snoozeUntil = serverReceivedAt + snoozeMinutes`, `expiresAt = min(TTL, snoozeUntil)`, `snoozeCount`·`remoteSnoozeCount` = 쓴 뒤 게이트 값, `ringingCycleId` = 증거 cycle.
5. 모든 effect의 `visibleActorId`는 행위자가 응답을 공유하면 행위자 ID, 아니면 null. effectId = effect ID(3.3, actionId, 대상, 종류).
- `expected`: `noFanOut`(null|이유), `effects[]`(순서까지: `targetUserId`, `type`, `targetConsentEpoch`, `membershipEpoch`, `expiresAt`, `snoozeUntil`, `snoozeCount`, `remoteSnoozeCount`, `ringingCycleId`, `visibleActorId`), `skipped`({대상: 이유}), `gates`({대상: 게이트}). 러너는 effectId도 3.3으로 확인한다.

**visibility[]**: `viewer`, `member`, `shareResponse`, `status`, `source` → 보는 사람이 본인이거나 공유 중이면 `{visible: true, status, source}`, 아니면 `{visible: false, status: null, source: null}`. 응답 공유는 전파 동의와 독립이다.

**groupView[]**: `viewer`, `rows[]`(`userId`, `shareResponse`, `status`, `source`, `respondedAt`) → 보이는 행 = 본인 행과 공유 중인 행(입력 순서), `hiddenCount` = 나머지 수, `publicUpdatedAt` = 공유 중인 행의 `respondedAt` 최댓값(본인 행도 공유 중일 때만, 없으면 null).
기대 `rows`는 `"<userId> <status> <source|null> <respondedAt|null>"` 문자열 목록(순서까지).

### 5.4 consentMatrix (PRD 9.1)

`type`(2) × 행위자 동의·scope(`off`/`allow-self`/`allow-group`) × `requested`(2) × 수신자 dismiss·snooze 동의(2×2) × `shareResponse`(2) = 96조합. `tools/reference.py`의 독립 공식이 기대값을 만든다.
고정 입력: GROUP 알람 `alarm`, 회차 (`alarm`, 버전 1, `plannedAt`), 행위자 participation은 그 종류만 `actorAllow`·`actorScope`(나머지 기본값), 대상 participation은 `recipientAllow*`와 두 consentEpoch `"1"`,
대상은 활성·epoch `"7"` MATCH·own NONE·빈 게이트·울림 증거(`ringingReportedAt`, true, cycle 아무 값), 요청은 `clientActionAt`·`serverReceivedAt`, actionId는 아무 UUID.
판정: `noFanOut`, `targeted`(대상에게 그 종류 effect가 있음), `skipped`(대상의 이유|null), `visibleActorId`(첫 effect의 값|null). 5.3 fanOut과 같은 함수다.

### 5.5 reconsent (오프라인 재동의 CAS, design/final, m4-api-gap 2.3-2)

매개변수 `alarm`, `user`(participation `userId` 기본값). Participation 기본값은 5.3과 같다. R0 = 마지막 확정 revision.

- **base 규칙**: `turnedOff` = 철회한 종류 중 R0에서 켜져 있던 것, `expectedRevision` = R0 + |turnedOff|.
  응답(마지막 철회의 답)의 revision이 `expectedRevision`과 같고 철회한 종류가 응답에서 모두 꺼져 있으면 응답을 새 base로 쓴다(`USE`), 아니면 그 사이 다른 쓰기가 있었던 것이라 grant를 보내지 않고 서버 값을 받는다(`REJECTED`, D6 보수적).
  응답이 없으면 철회도 없어야 하고(있으면 오류) confirmed를 그대로 쓴다. 다른 participation의 응답은 오류다.
- `base[]`: `confirmed`, `revoked`, `response`(선택) → `expected`: `turnedOff`(정렬), `expectedRevision`, `decision`(`USE`/`REJECTED`), `revision`(그 participation의 revision), 또는 `error: true`.
- `simulated[]`: 서버를 5.3 policy로 흉내 낸다. 서버 = `confirmed`에 `otherWrites`(`setAllow`, `bump`=revision + 1)를 적용하고, 철회 응답 = 그 서버에 `revoke(revoked)`. → `expected`: `decision`, `revision`, `dismissConsentEpoch`, `snoozeConsentEpoch`.
- `adopt[]`: `result` `ACCEPTED`(grant 200)면 source `EXPLICIT`, `REJECTED`(전송 전 거절·409)면 `SNAPSHOT`. 둘 다 서버 값을 그대로 받고 `unmet` = 대기 grant 중 서버가 허용하지 않는 종류. → `source`, `unmet`, dismiss 쪽 필드, `revision`.
- `local[]`: 5.3 localConsent에 아래를 더한 사본. `pendingGrant` = {종류, `baseRevision`(R0), `baseAllowed`(R0에서 켜진 종류), `revokedSince`}, `source`(`SNAPSHOT`/`LOCAL_REVOKE`/`EXPLICIT`), `unmet`.
  - `revokeLocally`: pendingRevoke에 더한다. 대기 grant가 있으면 그 종류를 `revokedSince`에 더하고(grant에 없던 종류도: `revoke-outside-the-grant-is-remembered`) grant에서 뺀다(종류가 비면 grant 없음). source `LOCAL_REVOKE`, unmet에서 뺀다.
  - `grantLocally`(`types`): 빈 집합은 오류(`expect: "ERROR"`). 대기 grant가 없으면 지금 confirmed로 R0·`baseAllowed`를, 지금 pendingRevoke로 `revokedSince`를 고정해 만든다(R0는 그 뒤 움직이지 않는다). 종류를 더하고 source `EXPLICIT`, unmet에서 뺀다. 임시 켜기는 수신을 허용하지 않는다.
  - `base`(`response` 선택, `expect`): 대기 grant 없음 또는 pendingRevoke 남음 → `ERROR`. 다른 participation의 응답 → `ERROR`(5.3 같은 participation). 응답 기본은 confirmed. `ReconsentCas` base 규칙(저장된 R0·baseAllowed·revokedSince로) → `"USE <revision>"`/`"REJECTED <revision>"`.
  - `accept`(`response`, `expect` 선택: `"ERROR"`만, 5.3 같은 participation): 더 새롭지 않으면 confirmed 기준으로 정리(grant 버림, source `SNAPSHOT`, unmet에 confirmed가 허용하지 않는 grant 종류를 더함). 더 새로우면 confirmed = 응답, grant 없음, source `EXPLICIT`, unmet = 응답이 허용하지 않는 grant 종류.
  - `reject`(`server`, `expect` 선택: `"ERROR"`만, 5.3 같은 participation): 더 새롭지 않으면 위와 같이 정리. 더 새로우면 confirmed = 서버 값, grant 없음, source `SNAPSHOT`, unmet에 서버가 허용하지 않는 grant 종류를 더한다.
  - `clearUnmet`: unmet을 비운다. `applyServer`·`revokeSettled`·`revokeDropped`는 5.3과 같다.
  - check: `allows`, `pendingRevoke`, `pendingGrant`(종류 목록|null), `grantBase`, `baseAllowed`, `revokedSince`, `source`, `unmet`, `revision`, `dismissConsentEpoch`, `receiver`. 종류 목록은 정렬해 비교한다.

**서버 쪽 계약**(이 스위트의 섹션은 모두 기기 쪽 판정이다):

- 철회 응답의 revision·epoch는 서버가 5.3 policy `revoke`로 만든다(꺼지는 종류마다 epoch + 1·scope `SELF_DEVICES`·revision + 1, 이미 꺼진 종류는 그대로). 서버 러너는 `consent` `policy`로 판정한다. `simulated`는 이 규칙으로 서버를 흉내 낸 기기 쪽 판정이다.
- 철회 요청은 `baseRevision` 없이 멱등이다. 참여 변경의 `baseRevision`이 서버 revision과 다르면 409 `REVISION_CONFLICT`와 함께 최신 participation을 돌려준다(기기는 그것을 `adopt` `REJECTED`로 받는다).
  HTTP 동작이라 fixture가 아니라 server-go-plan 3.2 블랙박스 비교 시험으로 판정한다(지금 Kotlin 근거는 `server` `S1aTest`).

### 5.6 draft (대기 초안, P8)

매개변수 `alarm`, `group`, `now`. **기본 내용**: 제목 `Wake`, `07:00`, 매일(127), `Asia/Seoul`, 시작 2026-10-20, 끝 없음, 켜짐. 확정 정의 `{revision, title}` = 그룹 `group`의 GROUP 알람, 기본 규칙, 버전 1(2026-10-19T00:00:00Z).

- `outcomes[]`: `status`(HTTP, null=응답 없음), `code` → `expected`. 위에서부터: null·401·408·429·5xx → `RETRY`; 2xx → `CONFIRMED`; 409 `REVISION_CONFLICT` → `CONFLICT`; 409 `IDEMPOTENCY_IN_PROGRESS` → `RETRY`; 404 → `REJECTED NOT_FOUND`; 그 밖 → `REJECTED <code>`(code 없으면 `HTTP_<status>`).
- `flows[]`의 `steps[]`:
  - `start`(`confirmed` 선택, `title`, `key`): 확정 정의가 있으면 그 revision과 내용의 복사본이 base, 없으면 새 GROUP 초안(base 없음, `baseRevision` 0, 서버에 만들기). 상태 `PENDING`.
  - `reedit`(`title`, `key`): base는 그대로, 새 내용·새 키, `PENDING`, 거절 이유 없음.
  - `retry`: 같은 base·키로 `PENDING`, 거절 이유 없음.
  - `answer`(`status`, `code`): 위 결과를 적용. CONFIRMED → 초안 없어짐, CONFLICT·RETRY → 그대로, REJECTED → 상태 `REJECTED`, `rejectCode`.
  - `resolved`(`latest` `{revision, title}`, `title`, `key`): 3-way 선택 뒤에만 base를 최신으로 바꾼다. 내용 = 기본 내용에 `title`, `PENDING`, 새 키.
  - check: `request`(`baseRevision` 0이면 `CREATE`, 아니면 `UPDATE`), `baseRevision`, `baseTitle`(null 가능), `draftTitle`, `status`, `rejectCode`, `key`, `dropped`(초안 없음).

### 5.7 merge (409 3-way 비교)

`cases[]`: `base`, `mine`, `latest`, `expected`, `resolve[]`(선택). 내용 필드 `title`, `time`(HH:MM, 유효성을 보는 입력은 HH:MM:SS도 쓴다), `weekdays`(비트셋), `zone`, `startDate`, `endDate`(null=없음), `enabled`, 생략은 5.6 기본 내용.
`mine`·`latest`는 `base` 위의 변경이다(키가 있으면 그 값, `endDate: null`은 지움).

- 필드는 `TITLE`, `TIME`, `REPEAT`(요일 + 끝 날짜를 한 필드로: 일회성은 끝 날짜가 없다), `ZONE`, `START_DATE`, `ENABLED` 순서다.
- 필드마다 mine 바뀜 = mine ≠ base, latest 바뀜 = latest ≠ base, 충돌 = 둘 다 바뀌고 mine ≠ latest. 기본 값: 충돌이면 latest 값, 아니면 바뀐 쪽의 값(한쪽만 바뀌면 그 쪽, 양쪽이 같은 값으로 바꾸면 그 값: `same-change-on-both-sides-is-no-conflict`에서 07:00 → 07:30), 아무도 안 바꾸면 base 값.
- `resolve(choices)`: 고른 필드는 그 쪽(`BASE`/`MINE`/`LATEST`)의 값, 나머지는 기본 값. 결과가 유효한 규칙이 아니면 null.
  유효한 규칙은 다음을 모두 만족하는 것이다(이 목록이 전부다): `weekdays`가 0~127, 일회성(`weekdays` 0)이면 끝 날짜 없음, 끝 날짜 ≥ 시작 날짜, `time`이 분 단위(초·소수 초 0), `zone`이 정규 IANA 이름(첫 글자가 영문자, `UTC±`·`GMT±`·`UT±` 오프셋 꼴 아님, 시간대 DB가 알고 그 DB의 ID가 입력과 글자까지 같음).
  제목 길이는 여기서 보지 않는다(제목 한도는 5.1 `edits`. 웹 병합은 내용 검사에서 제목 길이도 본다).
- `expected`: `merged` = `resolve({})`, `valid`(생략=true) = merged가 null 아님, `conflicts`·`mineOnly`(mine만 바뀜)·`latestOnly`(필드 순서),
  `needsChoice`(생략=conflicts) = 유효하면 conflicts, 아니면 mine ≠ latest인 모든 필드(한쪽 변경 포함). 자동 병합은 이 이상 하지 않는다.
- 렌더: `"<title>|<HH:MM>|<weekdays 비트셋>|<zone>|<startDate>|<endDate|null>|<true|false>"`, 결과 없음은 JSON null.
- 웹의 `web/src/schedules/merge.test.ts`도 이 스위트를 읽는다(매니페스트 없는 부분 러너, 8절).
- 동결 Kotlin 도메인은 유효하지 않은 규칙을 내용으로 만들지 못한다(`ScheduleRule`이 만들 때 거부). 그래서 Kotlin 러너는 한쪽이라도 만들어지지 않는 케이스에서 `merged` null과 `valid` false만 판정한다.

### 5.8 succession (D1 소유권 자동 승계)

매개변수 `now`, `inactiveAfterDays`(30, 구현 상수와 같아야 한다). `cases[]`: `candidates[]`(`userId`, `role` `ADMIN`|그 밖, `joinedAt`, `lastActiveAt`(null=본 적 없음), `leaving`(기본 false)) → `expected`(userId|null=보관).
자격 = 떠나는 중 아님 ∧ `lastActiveAt` 있음 ∧ `now − lastActiveAt < 30일`(30일 정각은 자격 없음). 자격자 중 Admin 먼저, `joinedAt` 이른 순, 같으면 `userId` 작은 순(문자열 비교)의 첫 사람.

## 6. 기타

### 6.1 sound (sound-plan)

| 섹션 | 판정 |
|---|---|
| `constants` | `default`, `fallback`, `systemDefault`, `bundled`(순서까지) = 구현 상수 |
| `ids[]` | `known` = `system_default` 또는 묶음 id(쓰기에 허용), `wellFormed` = 소문자·숫자·`_` 1~64자(모르는 id라도 보존) |
| `resolve[]` | `id`, `hasSystemAlarmSound` → `plays`: `system_default`이고 시스템 알람음이 있으면 `SYSTEM`, 묶음 id면 그 id, 그 밖은 `fallback` |
| `resourcePath[]` | 묶음 id → `sounds/<id>.wav`(JVM 데스크톱 0.1.x 자원 경로) |

### 6.2 sunTimes (편집 다이얼, 2026-12-02 결정)

매개변수 `toleranceMinutes`(2), `zoneTable`(`data/zone-coordinates.json`).

- `cases[]`: `zone`, `date`, 장소 `lat`·`lon`(선택, 없으면 시간대의 대표 장소) → `sunrise`·`sunset`(벽시계 일시) 또는 `polar` `day`(백야)/`night`(극야).
  "하루" = 정오가 그 날짜 현지 정오에 가장 가까운 태양일. 일출·일몰 = 태양 윗가장자리가 지평선 아래 0.833°(굴절 포함)인 순간. 앞뒤 날짜로 넘어갈 수 있다(레이캬비크 6월 일몰 00:04).
  판정: polar면 분류가 같아야 하고, 아니면 일출·일몰이 있고 각각 기대 벽시계(2.4로 instant로 바꾼 것)와 ±`toleranceMinutes`분 이내. 계산법은 정하지 않는다(Kotlin은 NOAA 근사, ±72° 안에서 약 1분).
- 대표 장소: `data/zone-coordinates.json`의 `zones` = {시간대: {`country`(ISO 3166), `position`(ISO 6709 `±DDMM±DDDMM` 또는 `±DDMMSS±DDDMMSS`)}}, tzdb zone.tab 그대로. 표에 없는 시간대(UTC, Etc/…, zone.tab에 없는 링크)는 장소가 없다.
  ISO 6709 읽기: 부호 × (도 + 분/60 + 초/3600), 위도 2자리·경도 3자리 도.
- `places[]`: `zone` → 표 조회 결과가 `lat`·`lon`과 ±1e-6°, `position`을 읽은 값도 ±1e-6°, `country` 같음. `position` null이면 장소 없음.
- 표 전체: 구현의 표는 `zoneTable`과 시간대 하나 더하거나 빠짐없이 같아야 한다(국가, 읽은 좌표). 표를 바꾸려면 `tools/zone-coordinates/generate.py data`로 새 zone.tab에서 다시 만든다.

### 6.3 protocol (PRD 7.3, FR-028)

wire 형식. 기대 바이트는 `tools/reference.py`가 명시한 필드 순서로 만든다.

- **wire 인코딩**: 공백 없는 JSON, 선언 순서, null 필드 생략, 비ASCII는 UTF-8 그대로, `"`·`\`·줄바꿈은 `\"`·`\\`·`\n`. 봉투 순서: `schemaVersion`, `eventId`, `channel`, `type`, `planAlgorithmVersion`, `engineCapabilities`, `targetUserId`, `targetDeviceId`, `sessionEpoch`, `groupId`, `membershipEpoch`, `aggregateId`, `aggregateRevision`, `eventSeq`, `effectId`, `originActionId`, `source`, `targetConsentEpoch`, `issuedAt`, `effectiveAt`, `expiresAt`, `payload`(본문 JSON 텍스트).
  `schemaVersion`·`planAlgorithmVersion`은 JSON 정수, 64비트 값은 decimal string. 본문 필드 순서는 `reference.py`의 `upsert_payload`·`stop_envelope`·hint 순서(PRD 7.3 표 순서). 그 밖의 제어 문자 이스케이프는 **미정**.
- **FCM data**: 봉투 필드마다 문자열 값(문자열은 그대로, 정수는 10진수, 배열은 JSON 텍스트, `payload`는 JSON 텍스트), null 생략. 크기 = 그 맵을 공백 없는 JSON 객체로 썼을 때 UTF-8 바이트 수. 한도 3,500B 이하. 되읽을 때는 `schemaVersion`·`planAlgorithmVersion`을 정수로, `engineCapabilities`를 배열로.
- **우선순위**: `COMMAND` 채널 명령(`STOP_OCCURRENCE`, `SNOOZE_OCCURRENCE`)이고 대상이 지금 울리고 있으면 `HIGH`, 그 밖 `NORMAL`. 다른 type은 모두 `STATE` 채널이다.

| 섹션 | 판정 | 주로 |
|---|---|---|
| `golden[]` | `wire`를 읽어 다시 쓰면 바이트가 같고, 본문도 다시 쓰면 같다. `fcmData` 맵과 `fcmBytes`가 같고 FCM 맵에서 되읽은 봉투가 같으며 한도 안. STOP은 1,500B 이하. Kotlin은 DTO↔도메인 왕복도 본다(권장) | 서버 쓰기, 단말 읽기 |
| `oversize` | 한도를 넘는 봉투 → `SYNC_FETCH_HINT`로 강등: 같은 eventId·대상·세션·그룹·epoch·aggregate·revision·eventSeq·issuedAt, `STATE` 채널, `effectId`·`originActionId`·`source`·`targetConsentEpoch`·`effectiveAt`·`expiresAt` 제거, 본문 `{type, aggregateId, revision, cursor, reason: "PAYLOAD_TOO_LARGE"}`. `fcmBytes`(원래), `hintWire`, `hintBytes`, 명령 강등 아님 | 서버 |
| `sizeBoundary[]` | `{"k": char×count + suffix}` 맵의 바이트 수와 한도 판정(ASCII·3바이트·이스케이프 2바이트·4바이트 경계) | 서버 |
| `decimal` | `valid`는 decimal string 왕복, `invalid`(빈 값, 앞자리 0, 부호, 지수, 소수, 공백, 2^63, hex)는 거부 | 전부 |
| `forwardCompat` | 클라이언트 디코드: 같은 schemaVersion에서 봉투·본문·중첩의 모르는 필드는 무시(FCM 맵의 모르는 키도), 더 높은 schemaVersion → `UNSUPPORTED` `SCHEMA_VERSION`(eventId 유지), 같은 schema의 모르는 type → `FAILED` `MALFORMED`(eventId 유지), JSON 객체 아님(배열 `notAnObject`, JSON으로 읽히지 않는 텍스트 `notJson`) → `FAILED` `NOT_JSON_OBJECT`(eventId 없음). Kotlin은 엄격 디코더가 모르는 필드를 거부하는지도 본다(구현 세부) | 단말 |
| `validator` | `base` 봉투에 케이스의 `set`(덮어쓰기)·`remove`(필드 제거)를, `ctx`에 케이스 `ctx`를 덮어 `now`에 검사 → `expect`(ACK 상태|null=받음)·`reason`. 순서: schemaVersion 지원 → `UNSUPPORTED SCHEMA_VERSION`, planAlgorithmVersion 다름 → `UNSUPPORTED PLAN_ALGORITHM`, 채널 ≠ type의 채널 → `FAILED CHANNEL_MISMATCH`, 명령인데 `expiresAt` 없음 → `FAILED COMMAND_TTL_MISSING`, 명령인데 `expiresAt − issuedAt > 120초` → `FAILED COMMAND_TTL_TOO_LONG`(PRD 7.3 제어 TTL: `STATE` 메시지에는 이 한도가 없다, `state-ttl-is-not-a-command-ttl`), 대상 사용자·기기 다름 → `STALE TARGET_MISMATCH`, sessionEpoch 다름 → `STALE SESSION_EPOCH`, groupId가 있고 이 기기의 `membershipEpochs[groupId]`가 없거나(그 그룹에 없음: 봉투가 epoch를 생략해도) 봉투의 epoch와 다름(생략 포함) → `STALE MEMBERSHIP_EPOCH`, `expiresAt`이 있고 `now ≥ expiresAt`(채널과 무관) → `STALE EXPIRED` | 단말 |
| `leftGroup[]` | `validator`의 `base`·`ctx` 위에 같은 형식의 케이스: 이 기기가 그 그룹에 없는데(`membershipEpochs`에 그 그룹 없음) 봉투가 `membershipEpoch`를 생략한 그룹 메시지 → `STALE MEMBERSHIP_EPOCH`. 동결 Kotlin은 없음끼리 같다고 받아들이는 결함이 있어 이 섹션을 건너뛴다(7.3) | 단말 |
| `priority[]` | `type`, `ringing` → `HIGH`/`NORMAL` | 서버 |
| `actionRequests` | 서버의 행동 요청 디코드: `valid`는 받고, `invalid`(모르는 필드 `targetUserIds`, 수로 쓴 `baseMemberRevision`, 앞자리 0)는 거부. 대상 목록은 서버만 정한다. Kotlin은 관대한 디코더가 그 필드를 버리는지도 본다(구현 세부) | 서버 |
| `instants[]` | `in` → `out`(2.3 표기) | 전부 |

### 6.4 stringEscaping

`value`가 러너 소스에 그 언어로 적은 문자열 `$name ${template} """ \ 한글` + 줄바꿈(LF)과 같아야 한다. fixture를 읽거나 코드에 넣는 경로가 `$`·삼중 따옴표·역슬래시·비ASCII·개행을 바꾸지 않는지 본다.
fixture를 런타임에 JSON으로 읽기만 하는 러너는 해당 없음으로 둘 수 있다.

## 7. 러너와 매니페스트

### 7.1 러너가 해야 하는 일

1. `shared/fixtures`를 저장소에서 직접(또는 바이트 그대로 복사해) 읽는다. 기대값을 러너 코드에 옮겨 적지 않는다.
2. 자기 **매니페스트**를 읽고, fixture 최상위 `*.json` 목록과 매니페스트의 스위트 목록이 다르면 실패한다.
3. 적용하는 섹션마다 판정한 항목 수를 세어 fixture의 선언과 대조한다. 항목은 판정(기대값 비교나 실패 기대 확인)을 하나 이상 했을 때만 센다. 섹션에 들어가거나 항목을 읽기만 한 것은 세지 않는다.
   배열 섹션은 원소 하나가 항목 하나이고 원소마다 정확히 한 번 판정해야 한다(판정한 수 = 원소 수). 객체 섹션은 판정한 항목이 하나 이상이어야 한다(예: `revision` `edits`의 `steps`가 비면 실패).
   러너가 읽지 않는 섹션(모르는 섹션), 빈 섹션, 수가 맞지 않는 섹션은 실패다. 매개변수에 대한 판정(`stringEscaping` `value`, `sunTimes` `zoneTable`, `recovery`의 모든 행동 포함 검사, `succession` `inactiveAfterDays`)은 어느 섹션에도 세지 않는다. 섹션 목록은 lint도 따로 검사한다(1절).
4. 판정 실패는 `스위트/케이스: 무엇 기대 <x> 실제 <y>` 꼴로 모두 모아 보고한다(첫 실패에서 멈추지 않는 것을 권장).
5. 모르는 `event`·`op`·`kind`와 열거 입력(`polar` 등)은 실패한다. 다른 연산으로 대신 실행하면 안 된다. `check`·`expected` 안의 모르는 키도 실패하는 것을 권장한다(Kotlin 러너는 무시한다, 8절).

### 7.2 매니페스트 형식

러너 옆의 `fixture-manifest.json`. `tools/lint.py`가 저장소에 추적되는 모든 매니페스트를 CI에서 검사한다.

```json
{
 "runner": "go-server",
 "description": "자유 설명",
 "suites": {
  "plan": "apply",
  "recovery": {"skip": "서버는 울리지 않는다"},
  "memberReducer": {"apply": ["serverView"], "skip": {"scenarios": "기기 이벤트 재생"}},
  "consent": {"apply": ["policy", "fanOut", "visibility", "groupView"], "skip": {"localConsent": "기기 사본 전용"}}
 }
}
```

- 키는 `runner`(필수, 이름), `description`(선택), `suites`(필수)만 둔다.
- `suites`는 fixture의 모든 스위트를 꼭 한 번씩 적는다. 값은 셋 중 하나다.
  - `"apply"`: 스위트 전체 적용.
  - `{"skip": "이유"}`: 스위트 전체 해당 없음. 이유는 비우지 않는다.
  - `{"apply": [섹션…], "skip": {섹션: 이유…}}`: 섹션(1절) 단위 분할. 그 스위트의 모든 섹션이 정확히 한쪽에 한 번 나오고, 양쪽 모두 하나 이상이다.
- 케이스 단위 제외는 없다. 한 섹션에 서버 규칙과 단말 규칙이 섞이면 fixture 섹션을 나눈다.
- 스위트를 추가하면 모든 매니페스트에 적어야 lint가 통과한다(새 스위트를 조용히 건너뛰지 못하게).

### 7.3 지금 러너

| 러너 | 매니페스트 | 실행 |
|---|---|---|
| Kotlin(`shared/conformance`, 동결 도메인 판정) | `shared/conformance/fixture-manifest.json`(모든 스위트 적용, 동결 도메인의 결함이 드러나는 memberReducer `revokedRedelivery`·protocol `leftGroup`만 skip, 고치지 않음) | `:shared` commonTest(JVM·Android 호스트), `:server` `SharedConformanceTest` |
| 웹 merge(`web/src/schedules/merge.test.ts`) | 없음(8절) | `pnpm -C web test` |
| 새 Android(`android/core/logic`, R1) | `android/core/logic/fixture-manifest.json`(섹션 분할, 7.4 단말 열) | `android/gradlew -p android :core:logic:test`(CI `android-next` 잡) |
| Go 서버(`server-go/internal/domain`, G2) | `server-go/internal/domain/fixture-manifest.json`(섹션 분할, 7.4 서버 열) | `cd server-go && go test -run TestFixtureConformance ./internal/domain`(CI `server-go` 잡: 시스템 tzdb와 Go 내장 tzdb로 두 번) |

새 러너 위치는 native-migration-plan 3.3절(Go `server-go/internal/domain`, Android `android/core/logic`, Swift `apple/LarmuKit`, 데스크톱 TS).

### 7.4 적용 표 (권장, 각 러너가 매니페스트로 확정)

실제 사용처(서버는 울리지 않고, 기기 사본·초안·병합은 단말에만 있다)를 기준으로 정했다. native-migration-plan 3.3절의 제안 표에서 바뀐 곳은 굵게 적었다.

| 스위트 | 서버(Go) | 단말(Android·Swift·데스크톱 TS) |
|---|---|---|
| wallTimeToUtc, plan, occurrenceId | 적용 | 적용 |
| recovery, reconcile | **해당 없음**(울림·기기 원장 없음) | 적용 |
| memberReducer | `serverView` 적용(그룹 현황·기록의 상태와 `dismissSource`), **`scenarios`·`revokedRedelivery` 해당 없음**(기기 이벤트 재생) | `scenarios`, `revokedRedelivery` 적용, `serverView` 해당 없음(서버 투영) |
| revision | `guard`, `epochs`, `prune`, `edits`, `receipts` 적용, **`alarmSequences` 해당 없음**(기기 사본) | **`receipts` 해당 없음**(서버 영수증), 나머지 적용 |
| snoozeGate, consentMatrix, succession | 적용 | succession 해당 없음, **snoozeGate·consentMatrix 해당 없음**(서버 수락·전파 판정, 단말 상한은 memberReducer) |
| consent | `policy`, `fanOut`, `visibility`, `groupView` 적용, `localConsent` 해당 없음 | `policy`, `localConsent` 적용, `fanOut`·`visibility`·`groupView` 해당 없음(서버 투영) |
| reconsent | **해당 없음**(섹션이 모두 기기 쪽 CAS). 서버 쪽 계약(5.5)은 철회 응답의 revision·epoch를 `consent` `policy`로, 낡은 `baseRevision`의 409와 최신 participation을 server-go-plan 3.2 블랙박스 비교 시험으로 판정 | 적용 |
| draft, merge | **해당 없음**(기기 쪽 초안·병합. 서버의 편집 CAS는 `revision` `edits`) | 적용 |
| sound | `constants`, `ids` 적용, `resolve`·`resourcePath` 해당 없음 | `constants`, `ids`, `resolve` 적용, `resourcePath`는 자원 경로가 같을 때만 |
| sunTimes | 해당 없음 | 편집 다이얼이 해·달을 그리면 적용 |
| protocol | `golden`, `oversize`, `sizeBoundary`, `decimal`, `priority`, `actionRequests`, `instants` 적용, **`forwardCompat`·`validator`·`leftGroup` 해당 없음**(수신 쪽) | `golden`, `decimal`, `forwardCompat`, `validator`, `leftGroup`, `instants` 적용, **나머지 해당 없음**(송신 쪽) |
| sha1, stringEscaping | 구현에 따라(3.4, 6.4) | 구현에 따라 |

## 8. 미정과 남은 정리

| 항목 | 지금 | 정할 것 |
|---|---|---|
| tzdata 버전 | fixture는 tzdata 2025b의 규칙(2026~2028 미래 전이 포함)을 가정한다. 러너는 환경 tzdb를 쓴다 | fixture가 가정하는 최소 버전과 서버 이미지·단말 tzdb가 다를 때의 처리(PRD 6.3.8 "확정 UTC fallback") |
| instant 정밀도 | `protocol` `instants`가 마이크로초 입력 → 9자리 표기를 고정한다. PostgreSQL은 마이크로초 | 나노초까지 필요한지, 마이크로초로 충분한지 |
| wire 이스케이프 | `"`·`\`·줄바꿈·비ASCII만 fixture가 고정한다 | 다른 제어 문자, `/`, U+2028/2029 표기 |
| 같은 순간에 여러 조건이 걸릴 때의 이유 | 4.2·5.2·5.3·6.3의 검사 순서를 규칙으로 적었지만 조합마다 fixture가 있지는 않다 | 이유 코드가 API·로그 밖으로 보이는 곳만 고정할지 |
| `actionResult`의 이유 | 대기 중이던 항목에 확정 반영이 거부돼도 결과는 APPLIED이고 Kotlin은 이유를 함께 돌려준다 | 이유를 비교 대상으로 둘지 |
| 웹 merge 러너 매니페스트 | 웹이 `merge.json`만 읽고 매니페스트가 없다 | 웹에도 매니페스트(merge만 적용)를 둘지 |
| 판정 키 엄격성 | Kotlin 러너는 `check`·`expected`의 모르는 키를 무시한다(모르는 `event`·`op`·`kind`·`polar`와 섹션 수 불일치는 실패) | Kotlin 러너도 실패하게 할지(동결 모듈 수정) |
| `plan` `display` 비교 | Kotlin 러너는 기대 `display` 객체를 문자열로 이어 비교해 키 순서에 기댄다(2.1과 어긋남). 지금 fixture는 질의 `display` 순서로 적혀 통과한다 | 시간대별 비교로 바꿀지 |
| lint 정수 범위 | lint는 64비트 decimal string의 2^63−1 상한과 32비트 값의 범위를 검사하지 않는다(러너가 읽을 때 걸린다) | lint에 범위 검사를 더할지 |
| 예외로 끝난 항목의 집계 | Kotlin 러너는 판정 전에 예외로 끝난 항목도 판정한 수에 넣는다(그 예외가 이미 실패로 보고되므로 판정은 실패한다) | 집계에서 빼서 수 불일치로도 드러낼지 |
| 서버 투영의 Kotlin 판정 | `serverView`는 Kotlin 러너가 서버와 같은 방식(확정 상태 + 적용 순서의 effect)으로 상태를 만들어 판정한다. 동결된 Kotlin 서버의 투영 함수 자체는 부르지 않는다(DB 필요) | Go 러너는 실제 투영 함수를 부르게 할 것(권장) |
| 키 이름 | `consent` `localConsent` check는 `pending`, `reconsent` `local` check는 `pendingRevoke`로 같은 값을 부른다. `draft`의 `status`는 HTTP 상태(정수)와 초안 상태(문자열) 두 뜻이다 | 다음 fixture 정리 때 이름을 맞출지 |

## 9. 바꾸는 절차

1. 기대값은 손으로 쓰거나 `tools/reference.py`처럼 따로 쓴 참조 구현으로 만든다. 어느 구현의 출력도 기대값으로 복사하지 않는다(native-migration-plan 3.4-4).
2. 의미가 바뀌면 이 SPEC을 같은 변경에서 고친다. 새 키는 2.2 표기를 따르고 `tools/lint.py`의 키 표에 넣는다. 새 섹션은 해당 절과 `tools/lint.py` `SECTIONS`에 함께 적는다.
3. 생성 대상(`sha1`, `occurrenceId`, `plan`, `protocol`, `consentMatrix`)은 `python3 -I shared/fixtures/tools/reference.py`로 다시 쓰고 diff가 없어야 한다(같은 명령이 `wallTimeToUtc`, `memberReducer`의 `serverView`와 serverState만으로 된 시나리오의 손계산을 재검사한다). 그다음 `python3 -I shared/fixtures/tools/lint.py`.
4. `shared/fixtures`나 SPEC을 바꾸는 커밋은 모든 러너가 CI에서 통과해야 병합한다(경로 필터 없음). 스위트를 더하거나 섹션 이름을 바꾸면 모든 매니페스트를 함께 고친다.
5. 회차 계획·ID 규칙을 바꾸면 `planAlgorithmVersion`과 namespace를 올리고, 모든 구현과 fixture를 같은 변경에 넣는다(native-migration-plan 3.4-6, ADR 0005).
