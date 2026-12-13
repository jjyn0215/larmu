# M2 계획 — Android 알람 엔진

기준: PRD-SRS 개정5 §3.1(종료 기준), §5.2, §6.3(1~10), §6.4(오프라인 행동·세션), §9.1/9.2, §10 M2 행(M0에서 이동한 Direct Boot·잠금 FSI·API29~35·실제 소리/진동·OEM 포함).
M1 shared(`OccurrencePlanner`·`OccurrenceId`·`Reconciler`·`MemberReducer`·`EffectGuard`·`LocalLedger`)를 그대로 호출한다. Android는 OS 어댑터만 갖고 계획/판정 로직을 복제하지 않는다.

## 컴포넌트

| 위치 | 구성 | 책임 |
|---|---|---|
| shared domain | `Compact.kt`(신규) `CompactOccurrence` | DE 최소 사본 ↔ `MemberOccurrence` 시드 변환(판정 아님). iOS 제한 실행 journal(§6.5)에도 쓸 수 있는 OS 비의존 형태 |
| shared domain | `Reconciler.reconcilePinned`(신규) | 규칙(CE) 없이 DE에 고정된 회차만 판정: 새 회차 생성·OUT_OF_PLAN 취소 없음, 나머지 결정은 기존 `reconcile`과 동일 경로 |
| shared:storage | `2.sqm`(v2→v3) | `device_alarm_setting`(기기별 소리/진동·수신 ON), `occurrence.applied_api`(EXACT/INEXACT 기록), reconcile 입력 축소 쿼리 |
| androidApp `engine` | `EngineCore`(순수 Kotlin) | 명령 처리: 대사·트리거·로컬 행동·timeout·DE 병합·원격 effect 적용. 포트 인터페이스에만 의존 → JVM 단위 테스트 |
| | 포트 `OsAlarmPort`/`RingingPort`/`DirectBootStore`/`EngineEnv` | AlarmManager·FGS/알림·DE 파일·권한/잠금 상태 |
| | `AndroidAlarmPort` | `setAlarmClock` 우선, 정확 권한 없음/SecurityException → `setAndAllowWhileIdle`+`applied_api=INEXACT`. 회차 ID data URI 고정 requestCode `FLAG_IMMUTABLE` PendingIntent |
| | `AtomicFileDirectBootStore` | DE(`createDeviceProtectedStorageContext`) `AtomicFile` JSON: 무장 회차 compact·모드·스누즈 분·명시 취소 표식·DE journal |
| | `AlarmReceiver` / `RecoveryReceiver` / `AlarmActionReceiver` | 트리거 시 원장 재검사+다음 회차 보충 / 복구 이벤트는 예약만 / 알림 버튼 행동 |
| | `AlarmRingingService` | 단일 FGS. `RingingPolicy` 타입, 진동 즉시+오디오 포커스 재시도, 반복 waveform, 회차별 10분/만료 deadline, 해제·스누즈·timeout 정리 |
| | `AlarmActivity` | 독립 task·showWhenLocked/turnScreenOn·finishAndRemoveTask, 최소 Compose(해제/스누즈·범위 표시·잠금 시 일반 이름) |
| | `ReconcileWorker` | WorkManager 고유 주기(15분) 대사, CE 해제 상태에서만 사용 |
| | `LetsAlarmApp`, `ForegroundTracker`, `EngineHost` | 앱 시작 대사, 앱 활성 시 내부 화면 전환, 단일 스레드 실행기 |
| androidApp `sync`(인터페이스만) | `OutboxUploader`(no-op) | 서버 전송은 M3. outbox 행은 PENDING 유지 |
| src/debug | `EngineProbeReceiver` | 스크립트 시험용 명령(생성·상태 덤프·행동). release 미포함 |

## 데이터 흐름

1. **정의 → 계획 → 예약**: 정의 저장(CE 트랜잭션) → `LocalLedger.reconcileAlarm`(shared `Reconciler`) → 결정별 OS 어댑터(REGISTER/REGISTER_SNOOZE=예약, CANCEL/FINALIZE=해제) → `markApplied` → DE 투영 재작성. 복구 이벤트는 모든 무장 회차를 같은 PendingIntent로 재등록(OS 목록 조회 안 함).
2. **트리거**: `AlarmReceiver`(goAsync) → CE면 `reconcileAlarm` 결정으로 판정(LATE_RING=새 울림 주기, RESUME_RING=기존 주기 재개, 그 외 STALE) → 같은 패스에서 다음 회차 보충 → `RingStarted` 기록 → FGS(정확 권한 有) 또는 제한 알림(無).
3. **행동/timeout**: 해제·스누즈·timeout·누락은 `DE journal 추가(fsync) → CE 반영(shared reducer, 행동은 journal+outbox 한 트랜잭션) → DE 투영 재작성` 순서. 그 다음 울림 정지/스누즈 예약. 거절(REJECTED)은 아무것도 쓰지 않는다.
4. **Direct Boot**: LOCKED_BOOT → DE compact+journal을 shared reducer로 재생 → `reconcilePinned` → 예약만(지연/재개는 즉시 트리거). 실제 울림은 알람 트리거에서. USER_UNLOCKED/BOOT_COMPLETED → DE journal을 CE에 멱등 병합 → 전체 대사 → DE 투영 재작성.

## DE/CE 저장 분리 (§6.3-7)

- CE(`ledger.db`, SQLDelight Android 드라이버): 정의·버전·회차 desired/applied·멤버 상태·journal·outbox·동의·세션 전부. 잠금 해제 전에는 열지 않는다.
- DE(JSON 1개): 회차별 `{id, alarmId, scheduleVersion, plannedAt, localDate, phase(SCHEDULED/RINGING/SNOOZED), snoozeUntil, cycleId, totalSnoozes, mode, snoozeMinutes}`, 명시 취소 표식 `{id, until}`, DE journal(RingStarted/RingTimedOut/RecoveryMissed/LocalAction). 제목·계정·토큰·동의 없음.
- 잠금 중에는 세션 만료/탈퇴를 판정하지 않고 DE 회차를 그대로 울린다. 그룹 원격 제어는 보류, 본인 행동은 DE journal(범위 SELF)로 남겼다가 병합한다.

## PRD 요구 ID 매핑

| PRD | 구현 |
|---|---|
| FR-009, §6.3.4/6.3.7, NFR-001 | `AlarmRingingService`, DE store, `reconcilePinned`, LOCKED_BOOT 예약만 |
| FR-014, §6.3.6/6.3.9, NFR-001 | 전체 재등록 대사(앱 시작·foreground·BOOT·USER_UNLOCKED·MY_PACKAGE_REPLACED·TIME_SET·TIMEZONE_CHANGED·정확 권한 변경·주기 작업), 10분 지연/60분 만료/역행 재울림 0 |
| FR-002(일부), §5.2 | `RingingCapabilities` 준비 상태(정확·FSI·알림·채널·음량·DND), 1분 시험 알람, POST_NOTIFICATIONS 맥락 요청 |
| §6.3.2/6.3.3, NFR-002 | 다음 2회차+현재 스누즈, setAlarmClock 우선·부정확 대안·`applied_api` 기록 |
| §6.3.5, §4 울림 화면 원칙 | `AlarmActivity`, FSI, 앱 활성 시 내부 전환 |
| §6.4 오프라인 행동, NFR-003/004 | journal+outbox 원자 기록 후 정지, 멱등 병합 |
| FR-010/011/025 수신 경계 | `EngineCore.applyRemoteEffect`(로컬 동의로 `EffectGuard`) — 전송 경로는 M3 |
| §3.1 종료 기준 | 10분 timeout=MISSED(미응답), 60분 만료 |
| NFR-010 | 상시 FGS/지속 연결 없음, WorkManager는 복구 어댑터만 |
| NFR-012 | shared 계측 테스트로 공통 fixture를 단말 ART/tzdb에서 실행 |

## 시험 계획

1. JVM 단위(`:androidApp:testDebugUnitTest`): `EngineCore`를 인메모리 SQLite+가짜 포트로(생성→무장, 트리거→울림·보충, 해제/스누즈/한도, timeout, 지연·누락·만료, 역행, Direct Boot 재생·병합·멱등, 정확 권한 없음, 시간대 변경, 동의 경계, 동시 알람). Robolectric(버전 고정)으로 AlarmManager/PendingIntent/수신기/서비스/WorkManager/매니페스트.
2. shared: `CompactOccurrence` 왕복·`reconcilePinned` 단위 테스트, reconcile fixture 시나리오 추가. storage: v2→v3 마이그레이션 동등성.
3. 계측: `:shared` commonTest를 instrumented로 단말에서 실행(conformance), androidApp 엔진 흐름 계측 테스트.
4. 스크립트(`docs/spikes/scripts/m2_probe.py`): redroid(API35) 상태/UI·프로토콜 회귀, 공식 에뮬레이터 API35/34/33/31·29(하나씩)에서 Direct Boot·PIN 잠금 FSI·FGS 타입·재부팅 복구. 실제 소리/진동·OEM·실기기는 증거 없으면 **미검증**.

## 진행 상태

| 단계 | 상태 |
|---|---|
| 0. 문서 읽기·계획 | 완료 (2026-10-15) |
| 1. shared 확장(compact·pinned)+storage v3 | 완료 (shared jvmTest 21, storage 12 통과) |
| 2. 엔진 코어+Android 어댑터+UI | 완료 (assembleDebug 통과, redroid 스모크: 울림 2ms·0x400·해제 정리) |
| 3. 단위/Robolectric 테스트 | 완료 (androidApp 36: EngineCore 17·Robolectric 11·Manifest 5·RingingPolicy 3) |
| 4. 계측·프로브 스크립트 | 완료 (`:shared` commonTest·`EngineDeviceTest` 단말 계측, `m2_probe.py`·`m2_emulator_run.sh`) |
| 5. redroid·에뮬레이터 시험 | 완료 (redroid 15케이스, 에뮬레이터 API29/31/32/33/34/35. 결함 2건 수정 후 재시험) |
| 6. 검증 명령·m2-verification.md·README(지금 worklog.md) | 완료 (2026-10-16) |

실제 소리/진동 출력·OEM·실기기는 미검증으로 남고, monotonic 스누즈 보정은 리뷰 반영에서 구현되어 에뮬레이터 API35에서 검증되었다([m2-verification.md](m2-verification.md) 8절).

## 후속(이연) 목록

- 볼륨 키로 스누즈/해제(접근성 단축) — M4 UI로 이연(리뷰 7). M2 울림 화면은 큰 해제/스누즈 버튼과 알림 액션만 제공한다.
- 그룹 원격 opt-out/세션 철회 시 현재 울림 취소는 서버 검증 경로와 함께 M3(로컬 수신 스위치 OFF는 M2에서 현재 울림까지 닫음).
- outbox 전송·지수 backoff(shared 큐 정책)·기록 보존/정리 — M3/M4.
